"""复核在粤分专业资料。先运行采集脚本，再离线从原件复现，--apply 在事务中补录。"""
import argparse
from collections import Counter, defaultdict
from pathlib import Path

from collect_gd_universities import (BASE, FIELDS, SOURCES, GDUT_FILES, XINHUA_FILES,
                                     check_scores, collect, collect_gdut, collect_xinhua)
from data_config import lock_dataset, mark_coverage, open_database, publish_version, record_import
from ranking_data import sync_score_options
from refresh_major_stats import rebuild_stats

PLAN = "enrollment_plan"
SCORE = "major_admission_score"
GROUP = "exam_year category batch school_code major_group".split()
KEY = GROUP + "major_name major_code major_note".split()


def identity(row, fields):
    return tuple(str(row.get(k) or "").strip() for k in fields)


def verify_groups(cur, plans, scores):
    cur.execute("""SELECT exam_year,category,batch,school_code,major_group,school_name,plan_count,min_score
                   FROM school_admission_score WHERE province='广东' AND exam_year IN (2025,2026)""")
    groups = defaultdict(set)
    for year, cat, batch, code, group, school, count, low in cur:
        groups[str(year), cat, batch, code, group].add((school, count, low))
    totals = Counter()
    for row in plans + scores:
        key = identity(row, GROUP)
        entries = groups.get(key, set())
        if len(entries) != 1 or row["school_name"] != next(iter(entries))[0]:
            raise ValueError(f"院校代码、名称或专业组未唯一匹配 {key}")
        _, planned, low = next(iter(entries))
        if "plan_count" in row:
            if "拟招生" in row["major_note"] or not row["subject_requirement"] or not planned:
                raise ValueError(f"计划未核实 {key}")
            totals[key] += row["plan_count"]
            if totals[key] > planned:
                raise ValueError(f"分专业计划人数超过考试院组计划，需核对 {key}")
        elif low is None or row["min_score"] < low:
            raise ValueError(f"专业最低分与组投档线不符 {key}")
    print("计划对应专业组", len(totals), "其中小于投档阶段组计划数的组",
          sum(n < next(iter(groups[k]))[1] for k, n in totals.items()), "不分摊差额")


def additions(cur, table, rows):
    fields = (FIELDS[table] + " province").split()
    new = {}
    for row in rows:
        key = identity(row, KEY)
        if key in new:
            raise ValueError(f"重复项目 {key}")
        new[key] = row
    incoming_groups = {identity(r, GROUP) for r in rows}
    scopes = {(r["exam_year"], r["school_code"]) for r in rows}
    for year, school_code in scopes:
        cur.execute(f"""SELECT {','.join(fields)} FROM {table}
                        WHERE province='广东' AND exam_year=%s AND school_code=%s""", (year, school_code))
        seen = set()
        for values in cur:
            old = dict(zip(fields, values, strict=True))
            if identity(old, GROUP) not in incoming_groups:
                continue
            key = identity(old, KEY)
            if key in seen or key not in new or identity(old, fields) != identity(new[key], fields):
                raise ValueError(f"{table} 已有同校数据与附件不一致，停止覆盖 {key}")
            seen.add(key)
        for key in seen:
            del new[key]
    return fields, [tuple(None if row[k] == "" else row[k] for k in fields) for row in new.values()]


def fill_verified_details(cur, plans):
    # 只有同组内所有计划选科一致时才能补组要求。深大另按专业全称及方向唯一对应专业代码。
    subjects, codes = defaultdict(set), defaultdict(set)
    for row in plans:
        key = identity(row, GROUP)
        subjects[key].add(row["subject_requirement"])
        if row["school_code"] == "10590" and row.get("major_code"):
            direction = row["major_note"].split("；")[0]
            name = row["major_name"] + (direction if direction.startswith("（") else "")
            codes[key + (name,)].add(row["major_code"])
    updates = [(next(iter(v)), *k) for k,v in subjects.items() if len(v)==1]
    if updates:
        cur.executemany("""UPDATE school_admission_score SET subject_requirement=%s
            WHERE province='广东' AND exam_year=%s AND category=%s AND batch=%s AND school_code=%s
            AND major_group=%s AND subject_requirement IS NULL""", updates)
    cur.execute("""SELECT id,exam_year,category,batch,school_code,major_group,major_name
                   FROM major_admission_score WHERE province='广东' AND exam_year=2026 AND school_code='10590'""")
    details = []
    for rid,year,cat,batch,code,group,name in cur.fetchall():
        key = str(year),cat,batch,code,group
        matching = codes.get(key + (name,), set())
        if key in subjects and len(subjects[key]) == 1:
            details.append((next(iter(subjects[key])), next(iter(matching)) if len(matching)==1 else None, rid))
    if details:
        cur.executemany("""UPDATE major_admission_score
                          SET subject_requirement=COALESCE(subject_requirement,%s),
                              major_code=COALESCE(major_code,%s) WHERE id=%s""", details)


def update_plans(cur, year):
    cur.execute("DELETE FROM major_filter_options WHERE province='广东' AND exam_year=%s", (year,))
    for dim, col in [("category","category"),("batch","batch"),("subject","subject_requirement")]:
        cur.execute(f"""INSERT INTO major_filter_options(province,exam_year,dim,value,cnt)
                        SELECT province,exam_year,%s,{col},COUNT(*) FROM enrollment_plan
                        WHERE province='广东' AND exam_year=%s AND {col} IS NOT NULL AND {col}<>''
                        GROUP BY province,exam_year,{col}""", (dim,year))
    rebuild_stats(cur)


def publish(cur, rows, folder, apply, gdut=False, xinhua=False):
    if apply:
        lock_dataset(cur)
    scores = [r for r in rows if "min_score" in r]
    plans = [r for r in rows if "plan_count" in r and r["batch"] != "专科批"]
    check_scores(scores, cur)
    files = {url:name for name,url in SOURCES.items()}
    if gdut:
        gdut_plans, gdut_scores = collect_gdut(folder, cur)
        plans.extend(gdut_plans)
        scores.extend(gdut_scores)
        files.update({url:name for name,(url,_) in GDUT_FILES.items() if url})
    if xinhua:
        xh_plans, xh_scores = collect_xinhua(folder, cur)
        plans.extend(xh_plans)
        scores.extend(xh_scores)
        files.update({url:name for name,(url,_) in XINHUA_FILES.items() if url})
    verify_groups(cur, plans, scores)
    changes = []
    for table, data in ((PLAN,plans), (SCORE,scores)):
        fields, additions_list = additions(cur, table, data)
        print(table, len(data), "核验通过，待新增", len(additions_list), Counter(r["school_name"] for r in data))
        if additions_list:
            changes.append((table, fields, additions_list, data))
    if not apply or not changes:
        return
    for table, fields, values, data in changes:
        cur.executemany(f"INSERT INTO {table} ({','.join(fields)}) VALUES ({','.join(['%s']*len(fields))})", values)
        if cur.rowcount != len(values):
            raise ValueError("写入数量不符")
        if table == PLAN:
            fill_verified_details(cur, plans)
            update_plans(cur, 2026)
            mark_coverage(cur, "广东", 2026, sorted({x["category"] for x in data}), "plan", "PARTIAL",
                          "已核对部分高校分专业计划，未收录的学校和批次请查当年招生目录")
        else:
            for year in sorted({r["exam_year"] for r in data}):
                sync_score_options(cur, "广东", year, apply=True)
                cats = sorted({x["category"] for x in data if x["exam_year"] == year})
                mark_coverage(cur, "广东", year, cats, "major_score", "PARTIAL",
                              "已补充部分高校公布的分专业录取及投档数据，仍有缺口")
            if gdut:
                totals = Counter()
                for r in gdut_scores:
                    totals[identity(r, GROUP)] += r["enroll_count"]
                cur.executemany("""UPDATE school_admission_score SET enroll_count=%s WHERE province='广东'
                                   AND exam_year=%s AND category=%s AND batch=%s AND school_code=%s
                                   AND major_group=%s AND enroll_count IS NULL""",
                                [(n,*k) for k,n in totals.items()])
    publish_version(cur)
    for table, _, _, data in changes:
        counts = Counter((r["source_url"],r["exam_year"],r["school_name"]) for r in data)
        for (url,year,school),count in counts.items():
            path = folder / files[url]
            is_plan = table == PLAN
            description = "招生计划" if is_plan else ("专业投档及录取人数" if school=="广东海洋大学" else "专业录取")
            record_import(cur,"plan" if is_plan else "major_score",url,path,count,
                          f"广东 {year} {school} {description}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--folder", type=Path, default=BASE)
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--with-manual", action="store_true")
    parser.add_argument("--gdut", action="store_true", help="同时核对广工原件和人工转录")
    parser.add_argument("--xinhua", action="store_true", help="同时核对广州新华学院原件和人工转录")
    args = parser.parse_args()
    rows = list(collect(args.folder, offline=True, with_manual=args.with_manual))
    with open_database(autocommit=False) as db, db.cursor() as cur:
        if not args.apply:
            cur.execute("START TRANSACTION READ ONLY")
        publish(cur, rows, args.folder, args.apply, args.gdut, args.xinhua)
        if args.apply:
            db.commit()


if __name__ == "__main__":
    main()
