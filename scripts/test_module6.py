# -*- coding: utf-8 -*-
"""任务6：概率评估内核（位次换算 / 概率评估 / 回测）接口验证脚本。"""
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
        with opener.open(req, timeout=120) as resp:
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


print("=== 登录 ===")
r = call("POST", "/api/user/auth/login", body=STUDENT)
if r.get("code") != 0:
    raise SystemExit("考生登录失败，请检查测试环境 DEMO_STUDENT_EMAIL 与 DEMO_STUDENT_PASSWORD")
token = r["data"]["token"]
print("  token 长度", len(token))
r_admin = call("POST", "/api/user/auth/login", body=ADMIN)
admin_token = r_admin["data"]["token"] if r_admin.get("code") == 0 else None

print("\n=== 模块6 位次↔同位分换算 ===")
r = call("GET", "/api/recommend/rank/convert" + q(province="广东", category="物理类",
                                                  fromYear=2024, toYear=2025, score=600), token)
c = r["data"] if r.get("code") == 0 else None
check("2024 年 600 分 -> 2025 同位分", c is not None and c.get("equivalentScore") is not None,
      f"位次={c.get('rank')} 同位分={c.get('equivalentScore')} 分数段={c.get('scoreBand')}" if c else r.get("message"))

r = call("GET", "/api/recommend/rank/convert" + q(province="广东", category="物理类",
                                                  fromYear=2024, toYear=2025, rank=20000), token)
c2 = r["data"] if r.get("code") == 0 else None
check("位次跨年换算(20000)", c2 is not None and c2.get("rank") == 20000, f"2025 同位分={c2.get('equivalentScore')}" if c2 else "")

r = call("GET", "/api/recommend/rank/convert" + q(province="广东", category="物理类",
                                                  fromYear=2024, toYear=2025), token)
check("分数与位次都缺失应报错", r.get("code") != 0, f"message={r.get('message')}")

print("\n=== 模块6 录取概率评估 ===")


def target(school):
    query = dict(province="广东", category="物理类", examYear=2025, batch="本科批",
                 schoolName=school, majorName="计算机科学与技术")
    response = call("GET", "/api/data/major/plans" + q(**query), token)
    rows = (response.get("data") or {}).get("records", [])
    if not rows:
        raise SystemExit(f"未找到{school}当年招生计划，无法验证录取评估")
    row = min(rows, key=lambda x: (x.get("tuition") or 999999, -(x.get("planCount") or 0)))
    return {**query, "score": 600, "subjectChoice": "物理+化学+生物",
            **{key: row.get(key) for key in ("schoolCode", "majorCode", "majorGroup", "enrollType", "majorNote")}}


body = target("深圳大学")
r = call("POST", "/api/recommend/probability", token, body)
p = r["data"] if r.get("code") == 0 else None
check("概率评估(深圳大学/计算机/600分)", p is not None and p.get("available") and 0 <= p["probability"] <= 1,
      f"概率={p.get('probabilityPercent')}% 分档={p.get('bucket')}" if p else r.get("message"))
if p and p.get("available"):
    print(f"      考生位次={p['candidateRank']} 预测门槛位次={p['predictedRank']} "
          f"位次法={p['pRank']} 线差法={p['pLine']} 综合={p['probability']}")
    print(f"      历史数据: " + "; ".join(
        f"{x['examYear']}年 {x['minScore']}分/{x['minRank']}位(线差{x['lineDiff']})" for x in p["history"]))
    check("概率分档合法", p["bucket"] in ("冲", "稳", "保"), p["bucket"])
    check("历史录取数据至少两年且不含目标年", len(p["history"]) >= 2
          and all(x["examYear"] < body["examYear"] for x in p["history"]), f"{len(p['history'])} 条")
    check("按当年计划匹配并明确模型版本", p.get("referenceOnly") is False
          and p.get("majorGroup") == body["majorGroup"] and p.get("modelVersion"))
    check("预测门槛位次为正数", p["predictedRank"] > 0, f"{p['predictedRank']}")

# 相对容易的目标：广州理工学院 计算机科学与技术
body2 = target("广州理工学院")
r = call("POST", "/api/recommend/probability", token, body2)
p2 = r["data"] if r.get("code") == 0 else None
check("较容易目标的概率更高", p and p.get("available") and p2 and p2.get("available") and p2["probability"] > p["probability"],
      f"广州理工={p2.get('probabilityPercent')}% vs 深圳大学={p.get('probabilityPercent')}%"
      if p and p2 else r.get("message"))
check("较容易目标分档为保", p2 is not None and p2.get("bucket") == "保", p2.get("bucket") if p2 else "")

# 历史数据不足的目标
body3 = {"province": "广东", "category": "物理类", "examYear": 2025,
         "rank": 30000, "schoolName": "不存在的大学", "majorName": "不存在的专业"}
r = call("POST", "/api/recommend/probability", token, body3)
check("历史不足返回 available=false", r.get("code") == 0 and r["data"].get("available") is False,
      f"reason={r['data'].get('reason') if r.get('code') == 0 else r.get('message')}")

r = call("POST", "/api/recommend/probability", token, {"province": "广东"})
check("缺少必填参数应报错", r.get("code") != 0, f"message={r.get('message')}")

print("\n=== 模块6 概率模型回测（2022-2024 -> 2025） ===")
r = call("GET", "/api/recommend/evaluate/backtest" + q(province="广东", category="物理类",
                                                       targetYear=2025, sampleSize=300), token)
check("普通考生不能调用回测接口", r.get("code") != 0, f"message={r.get('message')}")
r = call("GET", "/api/recommend/evaluate/backtest" + q(province="广东", category="物理类",
                                                       targetYear=2025, sampleSize=300), admin_token)
bt = r["data"] if r.get("code") == 0 else None
check("回测接口返回成功", bt is not None, r.get("message") or "")
if bt:
    check("回测披露样本与版本", bt.get("sampleId") and bt.get("modelVersion")
          and bt.get("sampleAnchor") == "MEDIAN" and "dataVersion" in bt)
    m = bt["metrics"]
    print(f"      目标专业数={bt['totalTargetsWithHistory']} 抽样={bt['sampledTargets']} "
          f"预测样本={bt['totalPredictions']} 门槛位次MAPE={bt['cutoffMape']}")
    for key in ("rank", "lineDiff", "combined", "baselineLastYear"):
        mm = m.get(key, {})
        print(f"      [{key}] size={mm.get('size')} accuracy={mm.get('accuracy')} "
              f"precision={mm.get('precision')} recall={mm.get('recall')} f1={mm.get('f1')} auc={mm.get('auc')}")
    combined = m.get("combined", {})
    for row in combined.get("buckets", []):
        print(f"      [分档] {row['bucket']} 样本={row['count']} 模拟达线率={row['cutoffPassRate']} "
              f"平均概率={row['avgProbability']}")
    check("回测样本量充足(>1000)", combined.get("size", 0) > 1000, f"size={combined.get('size')}")
    baseline = m.get("baselineLastYear", {}).get("accuracy", 0)
    check("综合模型准确率与强基线持平(差距<2%)", combined.get("accuracy", 0) >= baseline - 0.02,
          f"combined={combined.get('accuracy')} baseline={baseline}")
    check("综合模型 AUC > 0.6", combined.get("auc", 0) > 0.6, f"auc={combined.get('auc')}")
    check("分档校准表存在", isinstance(combined.get("calibration"), list) and len(combined["calibration"]) > 0,
          f"{len(combined.get('calibration') or [])} 档")
    buckets = {x["bucket"]: x for x in combined.get("buckets", [])}
    if "保" in buckets and "冲" in buckets:
        check("保档模拟达线率高于冲档", buckets["保"]["cutoffPassRate"] > buckets["冲"]["cutoffPassRate"],
              f"保={buckets['保']['cutoffPassRate']} 冲={buckets['冲']['cutoffPassRate']}")

r = call("GET", "/api/recommend/evaluate/backtest" + q(province="广东", category="不存在科类",
                                                       targetYear=2025, sampleSize=10), admin_token)
check("无历史数据回测应报错", r.get("code") != 0, f"message={r.get('message')}")

print("\n=== 鉴权 ===")
r = call("GET", "/api/recommend/evaluate/backtest" + q(province="广东", category="物理类", targetYear=2025))
check("未登录应 401", r.get("code") == 401, f"code={r.get('code')}")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
raise SystemExit(bool(fails))
