# -*- coding: utf-8 -*-
"""系统问题巡检脚本（只读）：接口边界、数据一致性、性能与权限。

说明：仅登录获取 token + GET / 纯计算型 POST（推荐、概率、回测、方案列表查询），
不创建/修改/删除任何业务数据。
"""
import json
import time
import urllib.error
import urllib.parse
import urllib.request

from demo_auth import ADMIN, PARENT, STUDENT, local_mock_enabled, temporary_email

BASE = "http://127.0.0.1:8080"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
findings = []


def call(method, path, token=None, body=None, timeout=90):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    t0 = time.time()
    try:
        with opener.open(req, timeout=timeout) as resp:
            body = json.loads(resp.read().decode("utf-8"))
            return {"http": resp.status, "body": body, "cost": time.time() - t0}
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            body = json.loads(raw)
        except Exception:
            body = raw[:300]
        return {"http": e.code, "body": body, "cost": time.time() - t0}
    except Exception as e:
        return {"http": -1, "body": str(e), "cost": time.time() - t0}


def short(r, limit=110):
    b = r["body"]
    if isinstance(b, dict):
        msg = str(b.get("message") or "")[:limit]
        return f"HTTP {r['http']} code={b.get('code')} {msg} ({r['cost']:.2f}s)"
    return f"HTTP {r['http']} raw={str(b)[:limit]} ({r['cost']:.2f}s)"


def record(section, name, r, note=""):
    line = f"[{section}] {name}: {short(r)}"
    if note:
        line += " | " + note
    findings.append(line)
    print(line)


def ok(r):
    return r["http"] == 200 and isinstance(r["body"], dict) and r["body"].get("code") == 0


def q(**kw):
    return "?" + urllib.parse.urlencode({k: v for k, v in kw.items() if v is not None})


def data_of(r):
    if isinstance(r.get("body"), dict) and isinstance(r["body"].get("data"), dict):
        return r["body"]["data"]
    return {}


def login(credentials):
    r = call("POST", "/api/user/auth/login", body=credentials)
    return r["body"]["data"]["token"] if ok(r) else None


print("=" * 20, "登录", "=" * 20)
stu = login(STUDENT)
par = login(PARENT)
admin = login(ADMIN)
print("student/parent/admin token:", bool(stu), bool(par), bool(admin))

print("\n" + "=" * 20, "A. 鉴权与错误语义", "=" * 20)
r = call("GET", "/api/data/university/page?page=1&size=1")
record("A", "未登录访问数据接口", r)
r = call("GET", "/api/data/university/page?page=1&size=1", stu)
record("A", "正常访问数据接口", r)
r = call("GET", "/api/user/auth/email-code", stu)
record("A", "email-code 用 GET（方法错误）", r)
unknown_email = temporary_email()
if local_mock_enabled():
    r = call("POST", "/api/user/auth/email-code", body={"email": unknown_email, "scene": "RESET"})
    record("A", "未注册邮箱获取找回验证码", r)
r = call("POST", "/api/user/auth/reset-password",
         body={"email": unknown_email, "code": "000000", "newPassword": "xxxxxx"})
record("A", "错误验证码重置密码", r)
r = call("POST", "/api/user/auth/register", body={"email": unknown_email, "password": "123", "code": "000000"})
record("A", "注册参数过短（校验错误语义）", r)
r = call("POST", "/api/user/auth/register", body={"email": STUDENT["email"], "password": "123456", "code": "000000"})
record("A", "已注册邮箱使用错误验证码重复注册", r)
# 登出后 token 是否失效（登出只影响该 token，不修改业务数据）
r2 = call("POST", "/api/user/auth/login", body=STUDENT)
tmp = r2["body"]["data"]["token"]
call("POST", "/api/user/auth/logout", tmp)
r = call("GET", "/api/user/auth/me", tmp)
record("A", "登出后旧 token 访问", r)
# 伪造身份头：用学生 token 但覆盖为管理员 ID/角色，访问管理员接口
req = urllib.request.Request(BASE + "/api/data/admin/stats")
req.add_header("Authorization", "Bearer " + stu)
req.add_header("X-User-Id", "1")
req.add_header("X-User-Role", "ADMIN")
t0 = time.time()
try:
    with opener.open(req, timeout=30) as resp:
        body = json.loads(resp.read().decode("utf-8"))
        print(f"[A] 学生 token + 伪造管理员头访问后台: HTTP {resp.status} code={body.get('code')} {str(body.get('message'))[:80]} ({time.time()-t0:.2f}s)")
except urllib.error.HTTPError as e:
    print(f"[A] 学生 token + 伪造管理员头访问后台: HTTP {e.code}")

print("\n" + "=" * 20, "B. 分页/参数边界", "=" * 20)
for path, name in [
    ("/api/data/university/page?page=0&size=10", "院校 page=0"),
    ("/api/data/university/page?page=-1&size=10", "院校 page=-1"),
    ("/api/data/major/page?page=0&size=10", "专业 page=0"),
    ("/api/data/score/page?page=0&size=10", "录取 page=0"),
    ("/api/data/ranking/page" + q(province="广东", examYear=2025, category="物理类", page=0, size=10), "一分一段 page=0"),
    ("/api/data/major/page?page=1&size=0", "专业 size=0"),
    ("/api/data/major/page?page=1&size=-5", "专业 size=-5"),
    ("/api/data/university/99999999/scores", "院校录取缺 province"),
    ("/api/data/university/abc", "院校 id 非数字"),
    ("/api/data/ranking/score-to-rank" + q(province="广东", examYear=2025, category="物理类"), "分数查位次缺 score"),
    ("/api/data/ranking/rank-to-score" + q(province="广东", examYear=2025, category="物理类", rank=0), "位次查分数 rank=0"),
    ("/api/data/score/page" + q(province="广东", examYear=2025, category="物理类", minScore=700, maxScore=600), "非法分数区间"),
    ("/api/data/ranking/page" + q(province="广东", examYear=2025, category="不存在"), "不存在科类的一分一段"),
    ("/api/data/score/page" + q(province="广东", examYear=2025, category="物理类", sortBy="不存在的排序"), "非法排序参数"),
    ("/api/data/major/page" + q(keyword="' OR 1=1 --", page=1, size=5), "关键字 SQL 注入尝试"),
]:
    r = call("GET", path, stu)
    record("B", name, r)

print("\n" + "=" * 20, "C. 查询性能", "=" * 20)
for path, name, timeout in [
    ("/api/data/major/page?page=1&size=100", "无条件专业检索", 90),
    ("/api/data/major/page" + q(province="广东", examYear=2025, category="物理类", page=1, size=20), "专业检索(广东2025物理类)", 90),
    ("/api/data/score/page?page=1&size=20", "录取检索(无条件，跨 31 省)", 90),
    ("/api/data/score/page" + q(province="广东", examYear=2025, category="物理类", page=1, size=20), "录取检索(广东2025物理类)", 90),
    ("/api/data/ranking/page" + q(province="广东", examYear=2025, category="物理类", page=1, size=20), "一分一段(广东2025物理类)", 90),
    ("/api/data/major/page?page=100000&size=100", "专业超大页码", 90),
    ("/api/data/score/page?page=50000&size=100", "录取超大页码（深分页）", 90),
]:
    r = call("GET", path, stu, timeout=timeout)
    note = ""
    if ok(r):
        d = data_of(r)
        note = f"records={len(d.get('records') or [])} total={d.get('total')}"
    record("C", name, r, note)

print("\n" + "=" * 20, "D. 权限越权（只读查询）", "=" * 20)
record("D", "学生调用家长 children 接口", call("GET", "/api/recommend/plan/children", stu))
record("D", "家长调用自己 children 接口", call("GET", "/api/recommend/plan/children", par))
record("D", "家长查看绑定考生方案列表", call("GET", "/api/recommend/plan/student/2", par))
record("D", "家长查看未绑定考生方案", call("GET", "/api/recommend/plan/student/1", par))
record("D", "学生访问管理员后台统计", call("GET", "/api/data/admin/stats", stu))
record("D", "学生访问用户管理", call("GET", "/api/user/admin/users", stu))
record("D", "管理员调用家长 children 接口", call("GET", "/api/recommend/plan/children", admin))
record("D", "访问不存在方案详情", call("GET", "/api/recommend/plan/99999999", stu))

print("\n" + "=" * 20, "E. 概率/推荐/回测边界", "=" * 20)
record("E", "概率：缺目标院校/专业", call("POST", "/api/recommend/probability", stu,
                                    {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600}))
record("E", "概率：不存在的院校专业", call("POST", "/api/recommend/probability", stu,
                                    {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600,
                                     "schoolName": "不存在的大学", "majorName": "不存在的专业"}))
record("E", "概率：未来年份 2026", call("POST", "/api/recommend/probability", stu,
                                   {"province": "广东", "category": "物理类", "examYear": 2026, "score": 600,
                                    "schoolName": "深圳大学", "majorName": "计算机科学与技术"}))
record("E", "概率：分数与位次严重不一致", call("POST", "/api/recommend/probability", stu,
                                     {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600, "rank": 400000,
                                      "schoolName": "深圳大学", "majorName": "计算机科学与技术"}))
record("E", "推荐：广东+综合（不存在科类）", call("POST", "/api/recommend/recommendation", stu,
                                       {"province": "广东", "category": "综合", "examYear": 2025, "score": 600}))
record("E", "推荐：位次极大", call("POST", "/api/recommend/recommendation", stu,
                              {"province": "广东", "category": "物理类", "examYear": 2025, "rank": 999999999,
                               "limitPerLayer": 3}))
r = call("POST", "/api/recommend/recommendation", stu,
         {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600, "limitPerLayer": 100})
record("E", "推荐：每档数量传 100（看后端是否限制）", r,
       f"limitPerLayer={data_of(r).get('limitPerLayer')}")
r = call("POST", "/api/recommend/recommendation", stu,
         {"province": "河南", "category": "理科", "examYear": 2025, "score": 600, "limitPerLayer": 3})
record("E", "推荐：河南+理科（其他省份候选池首次加载）", r,
       f"matched={data_of(r).get('matchedCount')}")
r = call("POST", "/api/recommend/recommendation", stu,
         {"province": "广东", "category": "物理类", "examYear": 2026, "score": 600, "limitPerLayer": 3})
record("E", "推荐：未来年份 2026", r, f"matched={data_of(r).get('matchedCount')}")
r = call("GET", "/api/recommend/evaluate/backtest" + q(province="广东", category="物理类",
                                                       targetYear=2025, sampleSize=50), stu)
record("E", "普通考生可调用回测计算接口（DoS 风险）", r,
       f"predictions={data_of(r).get('totalPredictions')}")
r = call("POST", "/api/recommend/recommendation", stu,
         {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600,
          "majorKeyword": "' OR 1=1 --", "limitPerLayer": 3})
record("E", "推荐关键字 SQL 注入尝试", r)

print("\n" + "=" * 20, "F. 管理后台", "=" * 20)
r = call("GET", "/api/data/admin/stats", admin)
record("F", "管理统计（缓存可能已预热）", r)
r = call("GET", "/api/data/admin/trend" + q(province="广东", category="物理类"), admin)
record("F", "趋势-广东物理类", r, f"years={len(data_of(r).get('years') or [])}")
r = call("GET", "/api/data/admin/trend" + q(province="河南", category="理科"), admin)
record("F", "趋势-河南理科", r, f"years={len(data_of(r).get('years') or [])}")
r = call("GET", "/api/data/admin/trend" + q(province="西藏", category="物理类"), admin)
record("F", "趋势-西藏物理类", r, f"years={len(data_of(r).get('years') or [])}")
r = call("GET", "/api/data/admin/trend/options" + q(province="广东"), admin)
record("F", "广东趋势科类选项", r,
       f"categories={[c.get('value') for c in (data_of(r).get('categories') or [])]}")
r = call("GET", "/api/data/admin/trend/options" + q(province="河南"), admin)
record("F", "河南趋势科类选项", r,
       f"categories={[c.get('value') for c in (data_of(r).get('categories') or [])]}")
r = call("GET", "/api/user/admin/users?page=1&size=10", admin)
record("F", "用户管理列表", r)

print("\n" + "=" * 20, "G. 院校列表排序质量", "=" * 20)
r = call("GET", "/api/data/university/page?sortBy=rank&page=1&size=10", stu)
if ok(r):
    recs = r["body"]["data"]["records"]
    print("[G] 默认综合排名前 10:", [(x.get("schoolName"), x.get("rankNo")) for x in recs])
r = call("GET", "/api/data/university/page?page=1&size=1", stu)
if ok(r):
    pass

with open(r"D:\Dev\FYP\.workbuddy\tmp\diagnose_findings.json", "w", encoding="utf-8") as f:
    json.dump(findings, f, ensure_ascii=False, indent=1)
print("\n已完成，findings 保存到 .workbuddy/tmp/diagnose_findings.json")
