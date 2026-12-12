# -*- coding: utf-8 -*-
"""任务5：录取数据检索 + 一分一段/位次换算接口验证脚本。"""
import json
import os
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

print("\n=== 模块5 录取数据检索 ===")
r = call("GET", "/api/data/score/page" + q(province="广东", examYear=2025, category="物理类",
                                           batch="本科批", minScore=600, maxScore=650,
                                           page=1, size=10), token)
check("组合检索(广东+2025+物理类+本科批+600~650)", r["code"] == 0 and r["data"]["total"] > 0,
      f"total={r['data']['total']}")
recs = r["data"]["records"]
check("检索结果均在分数区间内", len(recs) > 0 and all(600 <= x["minScore"] <= 650 for x in recs),
      f"首条={recs[0]['schoolName']}/{recs[0]['majorName']} {recs[0]['minScore']}分" if recs else "无数据")
if recs:
    print(f"      {recs[0]['examYear']} {recs[0]['schoolName']} {recs[0]['majorName']} "
          f"{recs[0]['minScore']}分 位次={recs[0]['minRank']} 批次线={recs[0].get('controlLine')} "
          f"线差={recs[0].get('lineDiff')} 录取={recs[0].get('enrollCount')}人")

r = call("GET", "/api/data/score/page" + q(province="广东", examYear=2025, category="物理类",
                                           minRank=1, maxRank=5000, page=1, size=10), token)
check("位次区间过滤(1~5000)", r["code"] == 0 and all(x["minRank"] <= 5000 for x in r["data"]["records"]),
      f"total={r['data']['total']}")

r = call("GET", "/api/data/score/page" + q(province="广东", examYear=2025, category="物理类",
                                           batch="本科批", page=1, size=5), token)
recs = r["data"]["records"]
check("批次线/线差已计算", len(recs) > 0 and recs[0].get("controlLine") == 436
      and recs[0].get("lineDiff") == recs[0]["minScore"] - 436,
      f"批次线={recs[0].get('controlLine')} 线差={recs[0].get('lineDiff')}" if recs else "无数据")

r = call("GET", "/api/data/score/page" + q(province="广东", examYear=2025, category="物理类",
                                           schoolKeyword="深圳大学", page=1, size=10), token)
check("院校关键字检索(深圳大学)", r["code"] == 0 and r["data"]["total"] > 0
      and all("深圳大学" in x["schoolName"] for x in r["data"]["records"]),
      f"total={r['data']['total']}")

r = call("GET", "/api/data/score/page" + q(province="广东", examYear=2025, category="物理类",
                                           majorKeyword="计算机", page=1, size=10), token)
check("专业关键字检索(计算机)", r["code"] == 0 and r["data"]["total"] > 0
      and all("计算机" in x["majorName"] for x in r["data"]["records"]),
      f"total={r['data']['total']}")

r = call("GET", "/api/data/score/page" + q(province="广东", examYear=2025, category="物理类",
                                           batch="本科批", sortBy="scoreAsc", page=1, size=10), token)
scores = [x["minScore"] for x in r["data"]["records"] if x["minScore"] is not None]
check("按分数升序排序", r["code"] == 0 and scores == sorted(scores), f"前3={scores[:3]}")

r = call("GET", "/api/data/score/page" + q(province="广东", examYear=2025, category="物理类",
                                           is985=1, page=1, size=10), token)
check("985 院校过滤", r["code"] == 0 and r["data"]["total"] > 0
      and all(x["is985"] == 1 for x in r["data"]["records"]), f"total={r['data']['total']}")

r = call("GET", "/api/data/score/page" + q(page=1, size=200), token)
check("分页大小上限 100", r["code"] == 0 and len(r["data"]["records"]) <= 100,
      f"实际返回={len(r['data']['records'])}")

r = call("GET", "/api/data/score/filters" + q(province="广东", examYear=2025), token)
check("录取检索筛选器", r["code"] == 0 and len(r["data"]["provinces"]) > 20
      and {"2022", "2023", "2024", "2025"} <= {str(y["value"]) for y in r["data"]["years"]}
      and len(r["data"]["categories"]) > 0,
      "省份=%d 年份=%d 科类=%d 批次=%d" % (len(r["data"]["provinces"]), len(r["data"]["years"]),
                                    len(r["data"]["categories"]), len(r["data"]["batches"])))

r = call("GET", "/api/data/score/page" + q(province="广东", examYear=2025, category="物理类",
                                           minScore=700, maxScore=600), token)
check("非法分数区间应报错", r["code"] != 0, f"message={r.get('message')}")

print("\n=== 模块5 一分一段 / 位次换算 ===")
r = call("GET", "/api/data/ranking/options" + q(province="广东", examYear=2025), token)
check("一分一段筛选器", r["code"] == 0 and len(r["data"]["provinces"]) > 20
      and len(r["data"]["categories"]) > 0,
      "省份=%d 年份=%d 科类=%d 批次=%d" % (len(r["data"]["provinces"]), len(r["data"]["years"]),
                                    len(r["data"]["categories"]), len(r["data"]["batches"])))

r = call("GET", "/api/data/ranking/control-lines" + q(province="广东", examYear=2025,
                                                      category="物理类"), token)
lines = {x["batch"]: x["controlLine"] for x in r["data"]} if r["code"] == 0 else {}
check("批次控制线(广东2025物理类)", lines.get("本科批") == 436 and lines.get("专科批") == 200,
      f"{lines}")

r = call("GET", "/api/data/ranking/page" + q(province="广东", examYear=2025, category="物理类",
                                             page=1, size=5), token)
records = r["data"]["records"] if r["code"] == 0 else []
check("一分一段表分页(广东2025物理类)", r["code"] == 0 and r["data"]["total"] > 500, f"total={r['data']['total']}")
check("一分一段按分数降序且含位次区间", len(records) > 1
      and records[0]["scoreValue"] >= records[-1]["scoreValue"] and records[0].get("rankRange"),
      f"最高分段={records[0]['score']} 累计={records[0]['cumulativeCount']}" if records else "无数据")

r = call("GET", "/api/data/ranking/score-to-rank" + q(province="广东", examYear=2025,
                                                      category="物理类", score=600), token)
s2r = r["data"] if r["code"] == 0 else None
check("分数->位次(600分)", s2r is not None and s2r["cumulativeCount"] > 0 and s2r.get("rankRange"),
      f"600分 -> 位次{s2r['cumulativeCount']} 区间{s2r['rankRange']} 批次={s2r['batch']}" if s2r else r.get("message"))

r = call("GET", "/api/data/ranking/rank-to-score" + q(province="广东", examYear=2025,
                                                      category="物理类", rank=s2r["cumulativeCount"]),
         token) if s2r else {"code": 1}
r2s = r["data"] if r.get("code") == 0 else None
ok_roundtrip = r2s is not None and (
    r2s["scoreValue"] == 600 if s2r and s2r.get("segmentCount", 0) > 0 else r2s["scoreValue"] >= 600)
check("位次->分数 与 分数->位次 往返一致", ok_roundtrip,
      f"位次{s2r['cumulativeCount'] if s2r else '?'} -> {r2s['score']}分" if r2s else r.get("message"))

r = call("GET", "/api/data/ranking/rank-to-score" + q(province="广东", examYear=2025,
                                                      category="物理类", rank=1), token)
check("位次1 -> 最高分段", r["code"] == 0 and r["data"]["scoreValue"] >= 690,
      f"scoreValue={r['data']['scoreValue']} 区间={r['data']['rankRange']}")

r = call("GET", "/api/data/ranking/score-to-rank" + q(province="广东", examYear=2025,
                                                      category="不存在科类", score=600), token)
check("不存在的科类应报错", r["code"] != 0, f"message={r.get('message')}")

r = call("GET", "/api/data/ranking/score-to-rank" + q(province="广东", examYear=2025,
                                                      category="物理类", score=999), token)
check("非法分数应报错", r["code"] != 0, f"message={r.get('message')}")

print("\n=== 鉴权 ===")
r = call("GET", "/api/data/coverage" + q(province="广东", examYear=2025, category="物理类"))
coverage = r.get("data") or []
check("游客可按省年科类查询数据覆盖",
      {x["dataset"] for x in coverage} >= {"plan", "ranking", "school_score", "major_score"}
      and all(x["province"] == "广东" and x["examYear"] == 2025 and x["category"] == "物理类"
              for x in coverage))
r = call("GET", "/api/data/score/page?page=1&size=1")
check("未登录可只读录取检索（游客模式）", r["code"] == 0 and len(r["data"]["records"]) == 1,
      f"code={r['code']}")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
raise SystemExit(bool(fails))
