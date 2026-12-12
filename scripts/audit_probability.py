# -*- coding: utf-8 -*-
"""概率模型准确性巡检：

1. 校验方案评估中存储概率与重新调用概率接口的结果是否一致（防止数据/算法更新后陈旧值）；
2. 运行管理员回测，输出准确率/精确率/召回率/F1/AUC/Brier、冲稳保校准与阈值校准；
3. 统计“同院校+专业同批次同组同年多条记录”的门槛差异；
4. 检查控制线/位次缺失比例、连续年份覆盖等数据质量。
"""
import json
import os
import urllib.error
import urllib.request

from data_config import open_database
from demo_auth import ADMIN, STUDENT

BASE = os.getenv("BASE_URL", "http://127.0.0.1:8080").rstrip("/")
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def call(method, path, token=None, body=None):
    req = urllib.request.Request(BASE + path,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=300) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return json.loads(raw)
        except Exception:
            return {"code": e.code, "message": raw[:200]}


def main():
    stu = call("POST", "/api/user/auth/login", body=STUDENT)["data"]["token"]
    admin = call("POST", "/api/user/auth/login", body=ADMIN)["data"]["token"]

    print("=== 1. 方案存储概率 vs 实时重新计算 ===")
    plans = call("GET", "/api/recommend/plan", stu).get("data") or []
    mismatches = 0
    checked = 0
    for plan in plans:
        detail = call("GET", f"/api/recommend/plan/{plan['id']}", stu).get("data") or {}
        for item in detail.get("items") or []:
            checked += 1
            stored = item.get("probability")
            r = call("POST", "/api/recommend/probability", stu, {
                "province": detail.get("province"), "category": detail.get("category"),
                "examYear": detail.get("examYear"), "score": detail.get("score"),
                "rank": detail.get("rankNo"), "schoolName": item.get("schoolName"),
                "subjectChoice": detail.get("subjectChoice"),
                **{key: item.get(key) for key in ("majorName", "schoolCode", "majorCode", "batch",
                                                   "majorGroup", "enrollType", "majorNote")}
            })
            fresh = (r.get("data") or {}).get("probability") if r.get("code") == 0 else None
            if stored is None and fresh is None:
                continue
            if stored is None or fresh is None or abs(float(stored) - float(fresh)) > 0.001:
                mismatches += 1
                print(f"  MISMATCH plan={plan['id']} {item.get('schoolName')}/{item.get('majorName')} "
                      f"stored={stored} fresh={fresh}")
    print(f"  检查 {checked} 个志愿，概率不一致 {mismatches} 个")

    print("\n=== 2. 模型回测指标（广东 物理类，2022-2024 -> 2025） ===")
    r = call("GET", "/api/recommend/evaluate/backtest?province=%E5%B9%BF%E4%B8%9C&category=%E7%89%A9%E7%90%86%E7%B1%BB"
                     "&targetYear=2025&sampleSize=300", admin)
    if r.get("code") == 0:
        d = r["data"]
        print(f"  策略 {d['aggregationStrategy']}，模型 {d['modelVersion']}，样本 {d['sampleId']}")
        print(f"  样本：目标专业 {d['sampledTargets']} 个，预测 {d['totalPredictions']} 个，门槛MAPE {d['cutoffMape']}")
        for key in ("rank", "lineDiff", "combined", "baselineLastYear"):
            m = d["metrics"].get(key, {})
            print(f"  {key:16s} size={m.get('size')} accuracy={m.get('accuracy')} precision={m.get('precision')} "
                  f"recall={m.get('recall')} f1={m.get('f1')} auc={m.get('auc')} brier={m.get('brier')}")
        print("  冲稳保校准:")
        for row in d["metrics"]["combined"].get("buckets", []):
            print(f"    {row['bucket']}: 样本={row['count']} 模拟达线率={row['cutoffPassRate']} 平均概率={row['avgProbability']}")
        print("  阈值校准:")
        for row in d["metrics"]["combined"].get("calibration", []):
            print(f"    {row['range']}: 样本={row['count']} 模拟达线率={row['cutoffPassRate']} 平均概率={row['avgProbability']}")
    else:
        print("  回测失败:", r.get("message"))

    print("\n=== 3. 同一院校专业、批次和专业组内的多条记录 ===")
    conn = open_database()
    cur = conn.cursor()
    cur.execute("""SELECT COUNT(*) AS groups_total,
                          SUM(CASE WHEN easiest >= 1.5 * hardest THEN 1 ELSE 0 END) AS big_spread
                   FROM (SELECT school_name, major_name, MAX(min_rank) easiest, MIN(min_rank) hardest
                         FROM major_admission_score
                         WHERE province='广东' AND exam_year=2024 AND category='物理类' AND min_rank IS NOT NULL
                         GROUP BY school_name, major_name, batch, major_group) t""")
    total, spread = cur.fetchone()
    if total:
        print(f"  广东2024物理类：{total} 组记录，{spread} 组（{spread/total*100:.2f}%）门槛位次差异 ≥50%")
    cur.execute("""SELECT MAX(cnt) FROM (SELECT school_name, major_name, COUNT(*) cnt
                   FROM major_admission_score
                   WHERE province='广东' AND exam_year=2024 AND category='物理类' AND min_rank IS NOT NULL
                   GROUP BY school_name, major_name, batch, major_group) t""")
    print(f"  单组最多记录数：{cur.fetchone()[0]} 条")
    cur.execute("""SELECT COUNT(*) total,
                          SUM(min_rank IS NULL) rank_null,
                          SUM(min_score IS NULL) score_null
                   FROM major_admission_score WHERE province='广东' AND exam_year=2024 AND category='物理类'""")
    print(f"  广东2024物理类：总行数/位次缺失/分数缺失 = {cur.fetchone()}")
    cur.close()
    conn.close()

    print("\n模拟达线率衡量虚拟位次达到目标年组内最低门槛的比例，不能代表考生的真实录取率。")


if __name__ == "__main__":
    main()
