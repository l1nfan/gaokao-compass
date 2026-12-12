# -*- coding: utf-8 -*-
"""广东 2026 数据导入验收：一分一段、控制线、本科批投档线、2026 推荐可用。"""
import json
import os
import sys
import urllib.error
import urllib.request

from data_config import open_database

sys.stdout.reconfigure(encoding="utf-8")
BASE = os.getenv("BASE_URL", "http://127.0.0.1:8080").rstrip("/")
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
fails = []


def call(method, path, body=None):
    req = urllib.request.Request(BASE + path,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 method=method)
    req.add_header("Content-Type", "application/json")
    try:
        with opener.open(req, timeout=120) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"code": e.code, "message": raw[:200]}


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + str(detail) if detail else ""))
    if not cond:
        fails.append(name)


conn = open_database()
cur = conn.cursor()

print("=== 2026 一分一段/控制线 ===")
cur.execute("""SELECT category, batch, control_line, COUNT(*), MIN(score_value), MAX(score_value),
                      MAX(cumulative_count)
               FROM score_ranking WHERE province='广东' AND exam_year=2026
               GROUP BY category, batch, control_line ORDER BY category, batch""")
rows = cur.fetchall()
for row in rows:
    print("  ", row)
check("2026 一分一段共 4 组（物理/历史 × 本科/专科）", len(rows) == 4)
check("物理本科控制线 425、历史本科 440", any(r[0] == "物理类" and r[1] == "本科批" and r[2] == 425 for r in rows)
      and any(r[0] == "历史类" and r[1] == "本科批" and r[2] == 440 for r in rows))

print("\n=== 2026 本科批投档线 ===")
cur.execute("""SELECT category,COUNT(*),COUNT(min_score),COUNT(min_rank),
                      SUM(filed_count=0 AND min_score IS NULL AND min_rank IS NULL),SUM(plan_count),SUM(filed_count)
               FROM school_admission_score WHERE province='广东' AND exam_year=2026 AND batch='本科批'
               AND category IN ('物理类','历史类') AND filed_count IS NOT NULL
               GROUP BY category ORDER BY category""")
school_rows = cur.fetchall()
print("  ", school_rows)
check("广东 2026 本科批 6043 条有效投档、4 组零投档及两科计划和投档总数", {r[0]:r[1:] for r in school_rows} == {
    "物理类": (4250, 4248, 4248, 2, 246816, 239161), "历史类": (1797, 1795, 1795, 2, 75031, 74979)})
cur.execute("""SELECT min_score, min_rank, batch_line_diff, school_province, is_985, plan_count, filed_count
               FROM school_admission_score
               WHERE province='广东' AND exam_year=2026 AND category='物理类' AND batch='本科批'
                 AND school_name='北京大学' AND major_group='（205）'""")
pg = cur.fetchone()
print("   北大物理205:", pg)
check("北大物理投档线解析正确", pg is not None and pg[0] == 690 and pg[1] == 110
      and pg[2:] == (265, "北京", 1, 40, 42), pg)

print("\n=== 2026 一分一段换算/控制线接口 ===")
status, body = call("GET", "/api/data/ranking/score-to-rank?province=%E5%B9%BF%E4%B8%9C"
                            "&examYear=2026&category=%E7%89%A9%E7%90%86%E7%B1%BB&score=600")
rank_data = body.get("data") or {}
check("2026 分数→位次可查", status == 200 and body.get("code") == 0
      and rank_data.get("scoreValue") == 600,
      f"{status} {body.get('code')}")
check("2026 本科分数→位次返回本科批/425", rank_data.get("batch") == "本科批"
      and rank_data.get("controlLine") == 425, rank_data)
status, body = call("GET", "/api/data/ranking/control-lines?province=%E5%B9%BF%E4%B8%9C"
                            "&examYear=2026&category=%E7%89%A9%E7%90%86%E7%B1%BB")
lines = (body.get("data") or []) if body.get("code") == 0 else []
check("2026 控制线接口返回本科 425", any(x.get("batch") == "本科批" and x.get("controlLine") == 425
                                          for x in lines), lines)

print("\n=== 2026 推荐 ===")
status, body = call("POST", "/api/recommend/recommendation", {
    "province": "广东", "category": "物理类", "examYear": 2026,
    "score": 600, "batch": "本科批", "limitPerLayer": 3
})
data = body.get("data") or {}
layers = data.get("layers") or {}
check("游客可用 2026 推荐", status == 200 and body.get("code") == 0
      and data.get("candidate", {}).get("examYear") == 2026
      and all((layers.get(k) or {}).get("count", 0) > 0 for k in ("chong", "wen", "bao")),
      f"{status} {body.get('code')} {body.get('message')}")
if data.get("planCoverage") != "COMPLETE" and data.get("referenceOnly"):
    check("缺少目标年计划时逐项标明仅供历史参考", all(
        item.get("referenceOnly") is True for group in layers.values() for item in group["items"]))
if data.get("planCoverage") == "PARTIAL" and not data.get("referenceOnly"):
    refs = (data.get("historicalReferences") or {}).get("items", [])
    check("部分计划下历史参考与正式推荐分开", bool(refs)
          and all(item.get("referenceOnly") is True for item in refs)
          and not any(item.get("referenceOnly") for group in layers.values() for item in group["items"]))
status, coverage = call("GET", "/api/data/coverage")
gd = {(v["dataset"], v["category"]): v["status"] for v in coverage.get("data") or []
      if v["province"] == "广东" and v["examYear"] == 2026}
check("广东分段与专业录取分别记录覆盖状态", status == 200
      and all(gd.get(("ranking", cat)) == "COMPLETE"
              and gd.get(("major_score", cat)) in ("PARTIAL", "COMPLETE") for cat in ("物理类", "历史类")))
print("   candidate:", data.get("candidate"), "pool:", data.get("candidatePool"))

cur.execute("""SELECT COUNT(*), SUM(school_province='未知'), SUM(school_name LIKE '%\\n%')
               FROM school_admission_score WHERE exam_year=2026 AND province='广东'""")
school_total, school_unknown, dirty_names = cur.fetchone()
print(f"  2026 院校投档：{school_total} 行，省份未知 {school_unknown}，校名含换行 {dirty_names}")
check("2026 投档院校省份/水印校名已清洗", school_unknown == 0 and dirty_names == 0,
      f"unknown={school_unknown}, dirty={dirty_names}")

print("\n=== 专业级 2026 数据状态 ===")
cur.execute("""SELECT category, COUNT(*),COUNT(DISTINCT major_group)
               FROM major_admission_score WHERE province='广东' AND exam_year=2026 AND batch='本科批'
               AND school_code='10590' GROUP BY category""")
major_counts = {c:(n,g) for c,n,g in cur.fetchall()}
check("深大 145 条专业录取对应 39 个专业组", major_counts == {"物理类": (105,31), "历史类": (40,8)}, major_counts)
cur.execute("""SELECT COUNT(enroll_count),SUM(enroll_count),SUM(filed_count) FROM school_admission_score
               WHERE province='广东' AND exam_year=2026 AND batch='本科批' AND school_code='10590'""")
counts = cur.fetchone()
check("深大专业组实录与投档人数分别记录", counts == (39,4746,4748), counts)
status, body = call("GET", "/api/data/score/filters?province=%E5%B9%BF%E4%B8%9C&examYear=2026")
filters = body.get("data") or {}
cur.execute("SELECT category, COUNT(*) FROM major_admission_score WHERE province='广东' "
            "AND exam_year=2026 GROUP BY category")
check("2026 年份和科类筛选与录取明细一致", status == 200 and body.get("code") == 0
      and "2026" in {str(y["value"]) for y in filters.get("years", [])}
      and {c["value"]: c["count"] for c in filters.get("categories", [])} == dict(cur.fetchall()))

cur.close()
conn.close()
print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
raise SystemExit(bool(fails))
