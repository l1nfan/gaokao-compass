# -*- coding: utf-8 -*-
"""任务4：院校/专业查询接口验证脚本。"""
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
    data = json.dumps(body).encode("utf-8") if body else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=60) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return {"code": e.code, "message": e.read().decode("utf-8")[:200]}


def q(**kw):
    return "?" + urllib.parse.urlencode({k: v for k, v in kw.items() if v is not None})


fails = []


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + detail if detail else ""))
    if not cond:
        fails.append(name)


print("=== 登录 ===")
r = call("POST", "/api/user/auth/login", body=STUDENT)
if r.get("code") != 0:
    r = call("POST", "/api/user/auth/login", body=ADMIN)
token = r["data"]["token"]
print("  token 长度", len(token))

print("\n=== 模块3 院校查询 ===")
r = call("GET", "/api/data/university/page" + q(province="广东", eduLevel="本科", page=1, size=3), token)
check("院校分页(广东+本科)", r["code"] == 0 and r["data"]["total"] > 0, f"total={r['data']['total']}")
recs = r["data"]["records"]
for x in recs[:3]:
    print(f"      {x['schoolName']} | {x['province']}{x['city']} | {x['schoolType']} | "
          f"985={x['is985']} 211={x['is211']} 双一流={x['isDoubleFirst']} | 排名={x['rankNo']} | 保研={x['gradRate']}")
check("列表不含简介大字段", "intro" not in recs[0], f"字段数={len(recs[0])}")

r = call("GET", "/api/data/university/page" + q(keyword="大学", is985=1, page=1, size=5), token)
check("院校检索(关键字+985)", r["code"] == 0 and r["data"]["total"] > 0, f"total={r['data']['total']}")

r = call("GET", "/api/data/university/page" + q(sortBy="master", page=1, size=3), token)
check("按硕士点数排序", r["code"] == 0 and r["data"]["records"][0]["masterPointCount"] is not None,
      f"首位={r['data']['records'][0]['schoolName']} 硕士点={r['data']['records'][0]['masterPointCount']}")

r = call("GET", "/api/data/university/filters", token)
check("院校筛选器", r["code"] == 0 and len(r["data"]["provinces"]) > 20,
      "省份=%d 类型=%d 性质=%d 层次=%d" % (len(r["data"]["provinces"]), len(r["data"]["schoolTypes"]),
                                    len(r["data"]["ownerships"]), len(r["data"]["eduLevels"])))

# 取一所广东院校做详情与历年录取
r = call("GET", "/api/data/university/page" + q(keyword="深圳大学", page=1, size=1), token)
uid = r["data"]["records"][0]["id"]
r = call("GET", f"/api/data/university/{uid}", token)
check("院校详情", r["code"] == 0 and r["data"]["schoolName"] == "深圳大学",
      f"简介长度={len(r['data'].get('intro') or '')}")
check("详情含学科评估", r["data"].get("disciplineEval") is not None)

r = call("GET", f"/api/data/university/{uid}/scores" + q(province="广东", category="物理类"), token)
check("院校历年录取(广东物理类)", r["code"] == 0 and len(r["data"]) > 0, f"{len(r['data'])} 条")
if r["data"]:
    x = r["data"][0]
    print(f"      {x['examYear']} {x['batch']} {x['majorGroup']} 最低分={x['minScore']} "
          f"位次={x['minRank']} 线差={x['batchLineDiff']} 选科={x['subjectRequirement']}")

r = call("GET", f"/api/data/university/{uid}/major-scores" + q(province="广东", category="物理类", examYear=2025), token)
check("院校专业录取(2025)", r["code"] == 0 and len(r["data"]) > 0, f"{len(r['data'])} 条")
if r["data"]:
    x = r["data"][0]
    print(f"      {x['majorName']} 最低分={x['minScore']} 位次={x['minRank']} 录取={x['enrollCount']}人")

r = call("GET", f"/api/data/university/{uid}/scores", token)
check("历年录取缺省份应报错", r["code"] != 0, f"message={r.get('message')}")

r = call("GET", "/api/data/university/99999999", token)
check("不存在的院校应报错", r["code"] != 0)

print("\n=== 模块4 专业查询 ===")
r = call("GET", "/api/data/major/page" + q(province="广东", examYear=2025, page=1, size=5), token)
check("专业聚合检索(广东2025)", r["code"] == 0 and r["data"]["total"] > 0, f"total={r['data']['total']}")
for x in r["data"]["records"][:5]:
    print(f"      {x['majorName']} | 开设院校={x['schoolCount']} | 招生计划={x['planTotal']} | 均学费={x['avgTuition']}")

r = call("GET", "/api/data/major/page" + q(keyword="计算机", province="广东", examYear=2025, page=1, size=5), token)
check("专业关键字检索", r["code"] == 0 and r["data"]["total"] > 0, f"total={r['data']['total']}")

r = call("GET", "/api/data/major/page" + q(province="广东", examYear=2025, subjectRequirement="首选物理，再选化学", page=1, size=3), token)
check("按选科要求筛选", r["code"] == 0 and r["data"]["total"] > 0, f"total={r['data']['total']}")

r = call("GET", "/api/data/major/page" + q(province="广东", examYear=2025, sortBy="planTotal", page=1, size=3), token)
check("按招生计划数排序", r["code"] == 0 and r["data"]["records"][0]["planTotal"] > 0,
      f"首位={r['data']['records'][0]['majorName']} 计划={r['data']['records'][0]['planTotal']}")

r = call("GET", "/api/data/major/plans" + q(majorName="计算机科学与技术", province="广东", examYear=2025, page=1, size=3), token)
check("专业招生明细", r["code"] == 0 and r["data"]["total"] > 0, f"total={r['data']['total']}")
for x in r["data"]["records"][:3]:
    print(f"      {x['schoolName']} | {x['majorGroup']} | 计划={x['planCount']}人 | "
          f"学制={x['durationYears']} | 学费={x['tuition']} | 选科={x['subjectRequirement']}")

r = call("GET", "/api/data/major/filters" + q(province="广东", examYear=2025), token)
check("专业筛选器", r["code"] == 0 and len(r["data"]["subjectRequirements"]) > 0,
      "省份=%d 年份=%d 科类=%d 批次=%d 选科=%d" % (
          len(r["data"]["provinces"]), len(r["data"]["years"]), len(r["data"]["categories"]),
          len(r["data"]["batches"]), len(r["data"]["subjectRequirements"])))
print("      选科要求取值:", [x["value"] for x in r["data"]["subjectRequirements"][:6]])

r = call("GET", "/api/data/major/page" + q(page=1, size=200), token)
check("分页大小上限 100", r["code"] == 0 and len(r["data"]["records"]) <= 100,
      f"实际返回={len(r['data']['records'])}")

print("\n=== 模块4 去重口径校验（源数据完全重复行已物理去重） ===")
t0 = time.time()
r = call("GET", "/api/data/major/page?page=1&size=100", token)
cost = time.time() - t0
check("无条件专业检索不超时(<10s)", r["code"] == 0 and cost < 10, f"耗时={cost:.2f}s")
check("无条件专业检索总数(1866 个专业)", r["code"] == 0 and r["data"]["total"] == 1866,
      f"total={r['data'].get('total') if r['code'] == 0 else r.get('message')}")

# 该专业在广东 2025 物理类的去重后真值（由源数据 GROUP BY 全部业务字段独立计算）：
# 明细 468 条、招生计划合计 11202 人、开设院校 386 所
r = call("GET", "/api/data/major/page" + q(keyword="计算机科学与技术", province="广东", examYear=2025,
                                            category="物理类", page=1, size=50), token)
rec = next((x for x in r["data"]["records"] if x["majorName"] == "计算机科学与技术"), None)
check("聚合结果存在(计算机科学与技术/广东2025/物理类)", rec is not None)
if rec:
    check("聚合招生计划总数准确(去重后=11202)", rec["planTotal"] == 11202, f"planTotal={rec['planTotal']}")
    check("聚合开设院校数准确(去重后=386)", rec["schoolCount"] == 386, f"schoolCount={rec['schoolCount']}")

all_rows = []
total = None
page = 1
while True:
    r2 = call("GET", "/api/data/major/plans" + q(majorName="计算机科学与技术", province="广东",
                                                  examYear=2025, category="物理类", page=page, size=100), token)
    if r2.get("code") != 0:
        break
    if total is None:
        total = r2["data"]["total"]
    all_rows.extend(r2["data"]["records"])
    if len(all_rows) >= total or not r2["data"]["records"]:
        break
    page += 1

plan_sum = sum((x.get("planCount") or 0) for x in all_rows)
check("专业明细总数与聚合口径一致(去重后=468)", total == 468, f"total={total}, 拉取={len(all_rows)}")
check("明细招生计划求和=聚合计划总数(=11202)", plan_sum == 11202, f"sum={plan_sum}")

biz_keys = set()
dup = 0
for x in all_rows:
    key = tuple(x.get(k) for k in [
        "schoolName", "schoolCode", "majorCode", "majorGroup", "majorNote",
        "subjectRequirement", "planCount", "durationYears", "tuition",
        "batch", "enrollType", "category", "examYear", "province"])
    if key in biz_keys:
        dup += 1
    biz_keys.add(key)
check("专业明细无完全重复行", dup == 0, f"重复={dup}, 行数={len(all_rows)}")
check("明细跨页主键稳定", len({x["id"] for x in all_rows}) == total)
if all_rows:
    subject = next(row["subjectRequirement"] for row in all_rows if row.get("subjectRequirement"))
    scoped = call("GET", "/api/data/major/plans" + q(
        majorName="计算机科学与技术", province="广东", examYear=2025, category="物理类",
        subjectRequirement=subject), token)
    data = scoped.get("data") or {}
    check("专业详情选科条件同步到列表与总数",
          data.get("total") == sum(x["subjectRequirement"] == subject for x in all_rows)
          and all(x["subjectRequirement"] == subject for x in data["records"]))
    school = all_rows[0]["schoolName"]
    scoped = call("GET", "/api/data/major/plans" + q(
        schoolName=school, majorKeyword="计算机", province="广东", examYear=2025, category="物理类"), token)
    records = (scoped.get("data") or {}).get("records", [])
    check("按院校与专业关键字联想当年计划",
          records and all(x["schoolName"] == school and "计算机" in x["majorName"] for x in records))

print("\n=== 鉴权 ===")
r = call("GET", "/api/data/university/page?page=1&size=1")
check("未登录可只读院校（游客模式）", r["code"] == 0 and len(r["data"]["records"]) == 1,
      f"code={r['code']}")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
raise SystemExit(bool(fails))
