# -*- coding: utf-8 -*-
"""任务9：方案整体风险评估 / 多方案对比 / 导出 接口验证脚本。"""
import json
import os
import time
import urllib.parse
import urllib.request

from demo_auth import ADMIN, STUDENT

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
        with opener.open(req, timeout=120) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return {"code": e.code, "message": e.read().decode("utf-8")[:300]}


def raw(method, path, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with opener.open(req, timeout=120) as resp:
        return resp.status, resp.headers.get("Content-Type"), resp.read()


fails = []


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + detail if detail else ""))
    if not cond:
        fails.append(name)


def login(credentials):
    r = call("POST", "/api/user/auth/login", body=credentials)
    return r["data"]["token"] if r.get("code") == 0 else None


print("=== 登录 ===")
token = login(STUDENT)
admin_token = login(ADMIN)
if not token or not admin_token:
    raise SystemExit("请检查独立测试库的考生和管理员账号")
suffix = str(int(time.time()))[-5:]

print("\n=== 模块9 方案风险评估 ===")
r = call("POST", "/api/recommend/plan", token, {"name": "评估方案" + suffix, "province": "广东",
                                                "examYear": 2025, "category": "物理类", "score": 600})
plan_id = r["data"]["id"]
items = [
    {"schoolName": "深圳大学", "majorName": "计算机科学与技术", "batch": "本科批"},
    {"schoolName": "广东工业大学", "majorName": "计算机科学与技术", "batch": "本科批", "majorGroup": "（202）"},
    {"schoolName": "广州理工学院", "majorName": "计算机科学与技术", "batch": "本科批"},
]
for it in items:
    call("POST", f"/api/recommend/plan/{plan_id}/item", token, it)

r = call("GET", f"/api/recommend/plan/{plan_id}/assessment", token)
a = r["data"] if r.get("code") == 0 else None
check("整体评估接口可用", a is not None and a["probabilities"]["evaluated"] == 3,
      r.get("message") or f"评估 {a['probabilities']['evaluated']}/{a['itemCount']} 个志愿")
if a:
    probs = a["probabilities"]
    print(f"      风险等级={a['riskLevel']} 顺序合理={a['orderOk']} 平均概率={probs['average']} "
          f"已评估覆盖率={probs['coveragePercent']}%")
    print(f"      冲{a['gradient']['chong']} 稳{a['gradient']['wen']} 保{a['gradient']['bao']} | "
          f"建议: {a['gradient']['tips']}")
    check("全部可评估时覆盖率为 100%", probs["coveragePercent"] == 100 and probs["unevaluated"] == 0)
    check("不再展示独立乘积估计", "atLeastOneAdmitted" not in probs and "atLeastOneAdmittedPercent" not in probs)
    check("披露模型与数据版本", bool(a.get("modelVersion")) and bool(a.get("dataVersion")) and bool(a.get("evaluatedAt")))
    check("院校集中度正确", a["gradient"]["schoolCount"] == 3 and a["gradient"]["maxSchoolSharePercent"] == 33.3)
    check("评估返回每个志愿的概率", len(a["items"]) == 3 and all(x.get("probability") is not None for x in a["items"]))
    check("风险等级与优化建议存在", bool(a["riskLevel"]) and isinstance(a["gradient"]["tips"], list))

print("\n=== 模块9 多方案横向对比 ===")
r = call("POST", "/api/recommend/plan", token, {"name": "对比方案B" + suffix, "province": "广东",
                                                "examYear": 2025, "category": "物理类", "score": 620})
plan_b = r["data"]["id"]
call("POST", f"/api/recommend/plan/{plan_b}/item", token,
     {"schoolName": "深圳大学", "majorName": "计算机科学与技术", "batch": "本科批"})
call("POST", f"/api/recommend/plan/{plan_b}/item", token,
     {"schoolName": "中山大学", "majorName": "计算机类", "batch": "本科批"})
r = call("GET", f"/api/recommend/plan/compare" + "?" + urllib.parse.urlencode({"ids": f"{plan_id},{plan_b}"}), token)
cmp = r["data"] if r.get("code") == 0 else None
check("多方案对比返回两套方案", cmp is not None and len(cmp["plans"]) == 2,
      r.get("message") or f"{len(cmp['plans']) if cmp else 0} 套")
if cmp:
    check("方案对比显示版本一致性", "versionMismatch" in cmp and all("modelVersion" in p for p in cmp["plans"]))
    for p in cmp["plans"]:
        print(f"      {p['name']}: {p['score']}分 志愿{p['itemCount']}个 平均概率={p['probabilities']['average']} "
              f"风险={p['riskLevel']}")

print("\n=== 模块9 导出 ===")
status, ctype, body = raw("GET", f"/api/recommend/plan/{plan_id}/export", token)
text = body.decode("utf-8-sig")
check("CSV 导出成功", status == 200 and "csv" in (ctype or ""), f"status={status} type={ctype}")
check("CSV 含表头与志愿数据", "院校名称" in text and "深圳大学" in text and "冲稳保" in text,
      f"长度={len(text)}")

print("\n=== 模块9 权限与边界 ===")
r = call("POST", "/api/recommend/plan", admin_token, {"name": "管理员方案" + suffix, "province": "广东",
                                                      "examYear": 2025, "category": "物理类", "score": 600})
admin_plan = r["data"]["id"] if r.get("code") == 0 else None
if admin_plan:
    r = call("GET", f"/api/recommend/plan/compare" + "?" + urllib.parse.urlencode(
        {"ids": f"{plan_id},{admin_plan}"}), token)
    check("对比他人方案应报错", r.get("code") != 0, f"message={r.get('message')}")
    call("DELETE", f"/api/recommend/plan/{admin_plan}", admin_token)

r = call("GET", f"/api/recommend/plan/assessment")
check("未登录应 401", r.get("code") == 401, f"code={r.get('code')}")

r = call("GET", f"/api/recommend/plan/compare" + "?" + urllib.parse.urlencode({"ids": "abc"}), token)
check("非法方案 id 应报错", r.get("code") != 0, f"message={r.get('message')}")

# 清理草稿
removed = [call("DELETE", f"/api/recommend/plan/{pid}", token) for pid in (plan_b, plan_id)]
check("清理测试方案", all(r.get("code") == 0 for r in removed))

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
raise SystemExit(1 if fails else 0)
