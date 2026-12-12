"""生成各省缺口清单，按一分一段推算同分区间。默认只读，--apply 只发布可复核的派生值与覆盖说明。"""
import argparse
import csv
import re
from collections import Counter
from pathlib import Path

from data_config import (ROOT, lock_dataset, mark_coverage, open_database,
                         publish_version, record_import)

SCORES = {"major_score": "major_admission_score", "school_score": "school_admission_score"}
NORMAL = ("物理类", "历史类", "文科", "理科", "综合")
BATCHES = ("本科批", "本科一批", "本科二批", "专科批", "普通类一段", "普通类二段",
           "平行录取一段", "平行录取二段", "本科一段", "本科二段")


def interval(score, value, segment, cumulative):
    # 合并分数段、人数为零、累计倒挂均不给出单一分数的推算。
    if not re.fullmatch(r"\d{1,3}(?:\.0+)?", str(score)) or int(float(score)) != value:
        return None
    if not value or not segment or not cumulative or value < 0 or segment < 0 or cumulative < segment:
        return None
    return cumulative - segment + 1, cumulative


def derive(cur):
    cur.execute("""SELECT province,exam_year,category,batch,score,score_value,segment_count,cumulative_count
                   FROM score_ranking WHERE category IN %s AND batch IN %s AND province NOT IN ('新疆','西藏')
                   AND score_value IS NOT NULL""", (NORMAL, BATCHES))
    bands = {}
    for p, y, c, batch, score, val, n, total in cur:
        key = p, y, c, batch, val
        bands[key] = interval(score, val, n, total) if key not in bands else None
    result = set()
    for dataset, table in SCORES.items():
        extra = ("AND enroll_type='普通类'" if dataset == "school_score" else
                 "AND COALESCE(major_note,'') NOT REGEXP '专项|单列|民族班|预科|定向|内高班|艺术|体育'")
        cur.execute(f"""SELECT id,province,exam_year,category,batch,min_score FROM {table}
                        WHERE min_rank IS NULL AND min_score > 0 AND category IN %s AND batch IN %s {extra}""",
                    (NORMAL, BATCHES))
        for rid, p, y, c, batch, score in cur:
            band = bands.get((p, y, c, batch, score))
            if band:
                result.add((dataset, rid, score, *band))
    return result


def valid_scores(table):
    if table == "school_admission_score":
        return " AND min_score > 0"
    if table == "major_admission_score":
        return " AND min_score > 0 AND COALESCE(major_note,'') NOT LIKE '%%专业投档口径%%'"
    return ""


def gaps(cur, year):
    """核查单位为考生省、科类、批次、校名。未匹配只生成线索，不推断专业条数。"""
    datasets = []
    for table in ("enrollment_plan", "school_admission_score", "major_admission_score"):
        fields = "SUM(plan_count)" if table == "enrollment_plan" else "COUNT(*)"
        valid = valid_scores(table)
        cur.execute(f"""SELECT province,category,batch,school_name,{fields} FROM {table}
                        WHERE exam_year=%s AND category IN %s {valid} GROUP BY 1,2,3,4""", (year,NORMAL))
        datasets.append({r[:4]: r[4] for r in cur})
    plans, filings, scores = datasets
    comparable = plans.keys() & filings.keys()
    absent = comparable - scores.keys()
    print(year, "计划与投档交集", len(comparable), "未匹配专业录取", len(absent))
    return [(*key, int(plans[key] or 0), filings[key]) for key in
            sorted(absent, key=lambda k: (k[0], -(plans[k] or 0), k))]


def gd_schools(cur, year):
    scopes = []
    for table, yr in (("enrollment_plan", year), ("school_admission_score", year),
                      ("major_admission_score", year), ("major_admission_score", year-1)):
        expr = "SUM(plan_count)" if table == "enrollment_plan" else "COUNT(*)"
        cur.execute(f"""SELECT school_name,COUNT(*),{expr} FROM {table}
                        WHERE exam_year=%s AND province='广东' AND category IN ('物理类','历史类')
                        AND batch='本科批' {valid_scores(table)} GROUP BY school_name""", (yr,))
        scopes.append({n:(cnt, int(total or 0)) for n,cnt,total in cur})
    plan, school, major, previous = scopes
    missing = (plan.keys() & school.keys()) - major.keys()
    print(year, "广东本科有计划和投档但无专业录取的校名", len(missing), "其中上一年有记录",len(missing & previous.keys()))
    return [(n,*plan[n],school[n][0],previous.get(n,(0,))[0]) for n in
            sorted(missing, key=lambda s:(s not in previous,-plan[s][1],s))]


def gd_groups(cur, year):
    """以考试院公布的专业组为清单。只计条数，不能据此判定一组内所有专业均已收齐。"""
    keys = "category,batch,school_code,major_group"
    where = "WHERE province='广东' AND exam_year=%s AND category IN ('历史类','物理类')"
    cur.execute(f"""SELECT {keys},COUNT(*),SUM(plan_count) FROM enrollment_plan {where}
                    GROUP BY 1,2,3,4""", (year,))
    plans = {r[:4]: r[4:] for r in cur}
    cur.execute(f"""SELECT {keys},COUNT(*) FROM major_admission_score {where}
                    {valid_scores('major_admission_score')} GROUP BY 1,2,3,4""", (year,))
    scores = {r[:4]: r[4] for r in cur}
    cur.execute(f"""SELECT {keys},school_name,enroll_type,plan_count,filed_count,enroll_count
                    FROM school_admission_score {where} AND filed_count IS NOT NULL
                    ORDER BY batch,category,plan_count DESC,school_code,major_group""", (year,))
    result = []
    seen = set()
    for row in cur:
        key = row[:4]
        if key in seen:
            raise ValueError(f"投档组重复，不能计算覆盖 {key}")
        seen.add(key)
        plan_count, seats = plans.get(key, (0, None))
        n = scores.get(key, 0)
        result.append((*row, plan_count, seats, n))
    print(year, "广东首次投档组", len(result), "有分专业计划的组", len(seen & plans.keys()),
          "有分专业录取的组", len(seen & scores.keys()))
    return result


def export(path, header, rows):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8-sig", newline="") as out:
        writer = csv.writer(out)
        writer.writerow(header.split())
        writer.writerows(rows)


def run(cur, year, output, apply):
    if apply:
        lock_dataset(cur)
    cur.execute("""SELECT province,exam_year,category,batch,score_value,COUNT(*) n
                   FROM score_ranking WHERE score_value IS NOT NULL
                   GROUP BY 1,2,3,4,5 HAVING n>1 LIMIT 1""")
    duplicate = cur.fetchone()
    if duplicate:
        raise ValueError(f"分段键重复，停止更新 {duplicate}")
    rows = derive(cur)
    print("可推算同分区间",dict(Counter(r[0] for r in rows)))
    cur.execute("SELECT dataset,score_id,score_value,first_rank,last_rank FROM admission_rank_estimate")
    old = set(cur.fetchall())
    if apply and old != rows:
        cur.execute("DELETE FROM admission_rank_estimate")
        if rows:
            cur.executemany("""INSERT INTO admission_rank_estimate
                (dataset,score_id,score_value,first_rank,last_rank) VALUES(%s,%s,%s,%s,%s)""", sorted(rows))
    missing = gaps(cur, year)
    export(output / f"national_{year}.csv", "生源省 科类 批次 院校 计划人数 投档记录数", missing)
    export(output / f"gd_{year}.csv", "院校 计划记录数 计划人数 投档记录数 上年专业录取记录数",
           gd_schools(cur, year))
    groups = gd_groups(cur, 2026)
    if groups:
        export(output / "gd_groups_2026.csv",
               "科类 批次 院校代码 专业组 院校 招生类型 投档阶段计划数 投档人数 实录人数 分专业计划条数 分专业计划人数 分专业录取条数",
               groups)
    # 提示经核查的学校交集缺口，未公布、名称差异和批次变化均可能导致未匹配。
    affected = Counter((p,c) for p,c,b,school,*_ in missing if b in BATCHES)
    if apply:
        for (province, category), count in affected.items():
            mark_coverage(cur, province, year, [category], "major_score", "PARTIAL",
                          f"{count} 个院校与批次组合有计划和投档，未按原校名匹配到专业录取，待核验")
        publish_version(cur)
        record_import(cur, "rank_estimate", "scripts/audit_admissions.py", __file__, len(rows),
                      "同省年科批次同分人数推算，不覆盖公布位次，不参与模型训练")
        record_import(cur, "quality_check", f"national_{year}.csv", output / f"national_{year}.csv",
                      len(missing), f"{year} 年计划和投档均有、未匹配专业录取的院校组合")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--year", type=int, default=2025)
    parser.add_argument("--output", type=Path, default=ROOT / ".work" / "audit")
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    with open_database(autocommit=False) as db, db.cursor() as cur:
        if not args.apply:
            cur.execute("START TRANSACTION READ ONLY")
        run(cur, args.year, args.output, args.apply)
        if args.apply:
            db.commit()


if __name__ == "__main__":
    main()
