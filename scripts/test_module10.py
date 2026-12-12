# -*- coding: utf-8 -*-
"""任务10：管理后台接口验证脚本（用户管理 / 数据总览 / 趋势 / 参数配置 / 数据维护 / 权限）。"""
import json
import os
import secrets
import time
import urllib.parse
import urllib.request

from demo_auth import ADMIN, STUDENT, register_student, temporary_email

BASE = os.getenv("BASE_URL", "http://127.0.0.1:8080").rstrip("/")
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def call(method, path, token=None, body=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=180) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return {"code": e.code, "message": e.read().decode("utf-8")[:300]}


def q(**kw):
    return "?" + urllib.parse.urlencode({k: v for k, v in kw.items() if v is not None})


fails = []


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + detail if detail else ""))
    if not cond:
        fails.append(name)


def login(credentials):
    r = call("POST", "/api/user/auth/login", body=credentials)
    return r["data"]["token"] if r.get("code") == 0 else None


print("=== 登录 ===")
admin_token = login(ADMIN)
stu_token = login(STUDENT)
if not admin_token or not stu_token:
    raise SystemExit("需要测试环境的管理员和考生账号，请检查 DEMO_ADMIN_* 和 DEMO_STUDENT_*")
print("  admin token 长度", len(admin_token or ""), " stu token 长度", len(stu_token or ""))

print("\n=== 模块10 用户管理 ===")
r = call("GET", "/api/user/admin/users/stats", admin_token)
stats = r["data"] if r.get("code") == 0 else None
check("用户统计", stats is not None and stats.get("total", 0) > 0,
      f"总用户={stats.get('total')} 考生={stats.get('students')} 家长={stats.get('parents')} 管理员={stats.get('admins')}"
      if stats else r.get("message"))

r = call("GET", "/api/user/admin/users" + q(page=1, size=5), admin_token)
page = r["data"] if r.get("code") == 0 else None
check("用户分页列表", page is not None and page["total"] > 0 and len(page["records"]) <= 5,
      f"total={page['total']}" if page else r.get("message"))
if page and page["records"]:
    check("用户列表不返回密码哈希", "passwordHash" not in page["records"][0], str(list(page["records"][0].keys())))

# 新建测试用户 -> 禁用 -> 登录失败 -> 启用 -> 重置密码
email = temporary_email()
r = register_student(call, email, "abc12345")
user = r.get("data") or {}
uid = user.get("id")
check("注册测试用户", r.get("code") == 0 and uid and user.get("email") == email, r.get("message") or "")
r = call("GET", "/api/user/admin/users" + q(keyword=email), admin_token)
records = (r.get("data") or {}).get("records", [])
found = uid and any(u["id"] == uid and u["email"] == email for u in records)
check("按邮箱找到本次注册的测试用户", found)
if found:
    prior = login({"email": email, "password": "abc12345"})
    r = call("POST", f"/api/user/admin/users/{uid}/status?status=0", admin_token)
    check("禁用用户", r.get("code") == 0 and r["data"]["status"] == 0, r.get("message") or "")
    r = call("POST", "/api/user/auth/login", body={"email": email, "password": "abc12345"})
    check("禁用后无法登录", r.get("code") != 0, f"message={r.get('message')}")
    r = call("POST", f"/api/user/admin/users/{uid}/status?status=1", admin_token)
    check("启用用户", r.get("code") == 0 and r["data"]["status"] == 1)
    check("重新启用不会恢复已撤销的会话", prior and call("GET", "/api/user/auth/me", prior).get("code") == 401)
    before_reset = login({"email": email, "password": "abc12345"})
    r = call("POST", f"/api/user/admin/users/{uid}/reset-password", admin_token)
    temp_pwd = (r.get("data") or {}).get("temporaryPassword") if r.get("code") == 0 else None
    check("重置密码返回有时限的临时密码", r.get("code") == 0 and temp_pwd and len(temp_pwd) >= 8
          and r["data"].get("expiresAt"),
          r.get("message") or "")
    check("重置后旧会话失效", before_reset and call("GET", "/api/user/auth/me", before_reset).get("code") == 401)
    r = call("POST", "/api/user/auth/login", body={"email": email, "password": temp_pwd})
    check("临时密码登录后必须改密", r.get("code") == 0 and r["data"]["user"].get("mustChangePassword") is True)
    if r.get("code") == 0:
        temporary = r["data"]["token"]
        check("临时会话不含考生档案且无档案权限", r["data"]["user"].get("profile") is None
              and call("GET", "/api/user/profile", temporary).get("code") == 403)
        changed = call("POST", "/api/user/auth/change-password", temporary,
                       {"oldPassword": temp_pwd, "newPassword": "Test!" + secrets.token_hex(8)})
        check("改密后临时会话也失效", changed.get("code") == 0
              and call("GET", "/api/user/auth/me", temporary).get("code") == 401)
    r = call("POST", "/api/user/auth/login", body={"email": email, "password": "123456"})
    check("旧默认密码 123456 不再可用", r.get("code") != 0)
    r = call("POST", f"/api/user/admin/users/{uid}/status?status=0", admin_token)

me = call("GET", "/api/user/auth/me", admin_token)["data"]
assert me["role"] == "ADMIN"
r = call("POST", f"/api/user/admin/users/{me['id']}/status?status=0", admin_token)
check("不能禁用当前管理员账号", r.get("code") != 0 and "不能禁用" in r.get("message", ""))
r = call("GET", "/api/user/admin/users", stu_token)
check("非管理员访问用户管理应报错", r.get("code") != 0, f"message={r.get('message')}")

print("\n=== 模块10 数据总览与趋势 ===")
r = call("GET", "/api/data/admin/stats", admin_token)
st = r["data"] if r.get("code") == 0 else None
check("数据总览", st is not None and st["tables"]["enrollment_plan"] > 3000000,
      f"招生计划={st['tables']['enrollment_plan']} 专业录取={st['tables']['major_admission_score']} "
      f"院校={st['tables']['university']}" if st else r.get("message"))
if st:
    check("去重标注", st.get("dedupEnabled") is True)

r = call("GET", "/api/data/admin/trend" + q(province="广东", category="物理类"), admin_token)
trend = r["data"] if r.get("code") == 0 else None
check("录取趋势数据", trend is not None and len(trend["years"]) >= 4,
      r.get("message") or f"{len(trend['years'])} 个年份, 最新={trend.get('latestYear')}")
if trend:
    for y in trend["years"]:
        print(f"      {y['examYear']}: 招生计划={y['planTotal']} 控制线={y['controlLine']} "
              f"平均分={y['avgScore']} 平均位次={y['avgRank']} 记录={y['recordCount']}")
    latest = [y for y in trend["years"] if y["examYear"] == 2025]
    check("2025 年控制线与计划数", bool(latest) and latest[0]["controlLine"] == 436 and latest[0]["planTotal"] > 0)
    check("热门院校 TOP10", len(trend.get("topSchools", [])) == 10,
          f"{len(trend.get('topSchools', []))} 所")
    for year in trend["years"]:
        if year.get("scoreStatus") == "PARTIAL":
            check("部分样本不计入全省均值", year["avgScore"] is None and year["avgRank"] is None
                  and year["schoolCount"] > 0 and year.get("scoreNote"))

print("\n=== 模块10 参数配置与数据维护 ===")
r = call("GET", "/api/data/admin/configs", admin_token)
configs = r["data"] if r.get("code") == 0 else None
check("获取系统参数", configs is not None and len(configs) >= 8, f"{len(configs) if configs else 0} 项")
if configs:
    path = "/api/data/admin/configs"
    key = "recommend.limit.per.layer"
    old = next(c for c in configs if c["configKey"] == key)
    version = old["version"]
    check("系统版本不可手工修改", all(c["configKey"] != "data.version" for c in configs))
    item = {"configKey": key, "configValue": "8" if old["configValue"] != "8" else "9", "version": version}
    invalid = call("PUT", path, admin_token,
                   [item, {"configKey": "probability.threshold.wen", "configValue": "1", "version": version}])
    check("非法阈值使整批作废", invalid.get("code") != 0
          and call("GET", path, admin_token)["data"] == configs)
    saved = call("PUT", path, admin_token, [item])
    changed = next((c for c in saved.get("data") or [] if c["configKey"] == key), None)
    try:
        check("更新系统参数", changed and changed["configValue"] == item["configValue"]
              and changed["version"] != version)
        check("拒绝覆盖后续配置", call("PUT", path, admin_token, [item]).get("code") != 0)
    finally:
        if changed:
            restored = call("PUT", path, admin_token,
                            [{"configKey": key, "configValue": old["configValue"], "version": changed["version"]}])
            check("恢复原始配置", restored.get("code") == 0)

r = call("GET", "/api/data/admin/import/status", admin_token)
imp = r["data"] if r.get("code") == 0 else None
check("数据导入状态", imp is not None and imp.get("dedupEnabled") is True,
      f"招生计划={imp.get('enrollmentPlan')} major_stats={imp.get('majorStats')}" if imp else r.get("message"))

t0 = time.time()
r = call("POST", "/api/data/admin/refresh-major-stats", admin_token)
cost = time.time() - t0
check("重建专业聚合表", r.get("code") == 0 and r["data"]["rows"] == 1866,
      f"rows={r['data'].get('rows') if r.get('code') == 0 else r.get('message')} 耗时={cost:.1f}s")
if imp and r.get("code") == 0:
    new_status = call("GET", "/api/data/admin/import/status", admin_token)
    check("重建后缓存版本变化", new_status.get("code") == 0
          and new_status["data"]["dataVersion"] != imp["dataVersion"])

print("\n=== 模块10 权限 ===")
r = call("GET", "/api/data/admin/stats", stu_token)
check("非管理员访问数据后台应报错", r.get("code") != 0, f"message={r.get('message')}")
r = call("GET", "/api/data/admin/stats")
check("未登录应 401", r.get("code") == 401, f"code={r.get('code')}")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
raise SystemExit(bool(fails))
