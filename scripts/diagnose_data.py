# -*- coding: utf-8 -*-
"""数据一致性与覆盖度巡检（只读 SQL）。"""
import os
import sys

import pymysql

sys.stdout.reconfigure(encoding="utf-8")
ENV = r"D:\Dev\FYP\fyp-server\.env"
pw = ""
for line in open(ENV, encoding="utf-8-sig"):
    line = line.strip()
    if line.startswith("MYSQL_PASSWORD="):
        pw = line.split("=", 1)[1].strip().strip('"').strip("'")

conn = pymysql.connect(host="127.0.0.1", port=3306, user="root", password=pw,
                       database="gaokao", charset="utf8mb4")
cur = conn.cursor()


def show(title, sql, params=None, limit=30):
    print("\n### " + title)
    cur.execute(sql, params or ())
    rows = cur.fetchall()
    for r in rows[:limit]:
        print("   ", r)
    if len(rows) > limit:
        print(f"    ... 共 {len(rows)} 行")


print("=" * 70)
print("一、数据规模与年份覆盖")
print("=" * 70)
for t in ["school_admission_score", "major_admission_score", "enrollment_plan", "score_ranking"]:
    cur.execute(f"SELECT MIN(exam_year), MAX(exam_year), GROUP_CONCAT(DISTINCT exam_year ORDER BY exam_year), COUNT(*) FROM {t}")
    print(t, cur.fetchone())

show("专业录取：各省份年份覆盖（<4 年的省份）",
     """SELECT province, COUNT(DISTINCT exam_year) yc,
               GROUP_CONCAT(DISTINCT exam_year ORDER BY exam_year) years
        FROM major_admission_score GROUP BY province HAVING yc < 4 ORDER BY yc, province""")

show("招生计划：各省份年份覆盖（<4 年的省份）",
     """SELECT province, COUNT(DISTINCT exam_year) yc,
               GROUP_CONCAT(DISTINCT exam_year ORDER BY exam_year) years
        FROM enrollment_plan GROUP BY province HAVING yc < 4 ORDER BY yc, province""")

show("2025 年是否缺失河南/西藏等省份的专业录取数据",
     """SELECT province, COUNT(*) FROM major_admission_score WHERE exam_year = 2025 GROUP BY province ORDER BY province""", limit=40)

print("\n" + "=" * 70)
print("二、科类覆盖")
print("=" * 70)
show("科类集合统计（专业录取表）",
     """SELECT category, COUNT(*) cnt, COUNT(DISTINCT province) provinces
        FROM major_admission_score GROUP BY category ORDER BY cnt DESC""")
show("省份 -> 科类集合（示例，全部）",
     """SELECT province, GROUP_CONCAT(DISTINCT category ORDER BY category) cats,
               COUNT(DISTINCT category) cat_cnt
        FROM major_admission_score GROUP BY province ORDER BY cat_cnt, province""", limit=40)
show("一分一段表省份数/科类",
     """SELECT province, GROUP_CONCAT(DISTINCT category ORDER BY category) cats FROM score_ranking GROUP BY province ORDER BY province""", limit=40)
show("一分一段表 batch 为空的省份（不分批次）",
     """SELECT province, COUNT(*) FROM score_ranking WHERE batch IS NULL GROUP BY province""")
show("一分一段表年份覆盖（<4 年的省份）",
     """SELECT province, COUNT(DISTINCT exam_year) yc, GROUP_CONCAT(DISTINCT exam_year ORDER BY exam_year) years
        FROM score_ranking GROUP BY province HAVING yc < 4 ORDER BY province""")

print("\n" + "=" * 70)
print("三、数据质量")
print("=" * 70)
show("招生计划关键字段空值",
     """SELECT COUNT(*) total,
               SUM(plan_count IS NULL) plan_count_null,
               SUM(tuition IS NULL) tuition_null,
               SUM(duration_years IS NULL) duration_null,
               SUM(major_group IS NULL) group_null
        FROM enrollment_plan""")
show("专业录取关键字段空值",
     """SELECT COUNT(*) total,
               SUM(min_score IS NULL) score_null,
               SUM(min_rank IS NULL) rank_null,
               SUM(enroll_count IS NULL) enroll_null
        FROM major_admission_score""")
show("院校录取关键字段空值",
     """SELECT COUNT(*) total, SUM(min_score IS NULL) score_null,
               SUM(min_rank IS NULL) rank_null, SUM(enroll_count IS NULL) enroll_null
        FROM school_admission_score""")
show("院校表排名空值",
     """SELECT COUNT(*) total, SUM(rank_no IS NULL) rank_null,
               COUNT(DISTINCT rank_no) distinct_rank FROM university""")
show("一分一段重复键（省份+年份+科类+批次+分数段）",
     """SELECT COUNT(*) FROM (
          SELECT province, exam_year, category, IFNULL(batch,''), score_value, COUNT(*) c
          FROM score_ranking GROUP BY province, exam_year, category, IFNULL(batch,''), score_value HAVING c > 1
        ) t""")
show("一分一段累计人数非单调异常（按分数升序累计应不增）",
     """SELECT COUNT(*) FROM (
          SELECT province, exam_year, category, IFNULL(batch,'') b, score_value, cumulative_count,
                 LAG(cumulative_count) OVER (PARTITION BY province, exam_year, category, IFNULL(batch,'')
                                             ORDER BY score_value) prev
          FROM score_ranking WHERE cumulative_count IS NOT NULL
        ) t WHERE prev IS NOT NULL AND cumulative_count > prev""")
show("批次控制线覆盖：专业录取中的(省,年,科类,批次)有多少缺控制线",
     """SELECT COUNT(*) FROM (
          SELECT DISTINCT province, exam_year, category, batch
          FROM major_admission_score
          WHERE batch IS NOT NULL AND batch <> ''
        ) a
        LEFT JOIN (
          SELECT DISTINCT province, exam_year, category, batch FROM score_ranking
          WHERE control_line IS NOT NULL AND batch IS NOT NULL
        ) c USING (province, exam_year, category, batch)
        WHERE c.batch IS NULL""")
show("缺失控制线样例（广东）",
     """SELECT DISTINCT a.province, a.exam_year, a.category, a.batch
        FROM major_admission_score a
        LEFT JOIN (SELECT DISTINCT province, exam_year, category, batch FROM score_ranking
                   WHERE control_line IS NOT NULL AND batch IS NOT NULL) c
          USING (province, exam_year, category, batch)
        WHERE a.province='广东' AND c.batch IS NULL
        ORDER BY a.exam_year DESC LIMIT 10""")
show("专业录取表完全重复行（抽样：广东 2025 物理类）",
     """SELECT COUNT(*) FROM (
          SELECT school_name, major_name, major_group, batch, min_score, min_rank, enroll_count, COUNT(*) c
          FROM major_admission_score
          WHERE province='广东' AND exam_year=2025 AND category='物理类'
          GROUP BY school_name, major_name, major_group, batch, min_score, min_rank, enroll_count
          HAVING c > 1) t""")
show("招生计划表去重校验（重复组数）",
     """SELECT COUNT(*) FROM (
          SELECT exam_year, school_name, school_code, category, batch, enroll_type, major_name,
                 major_code, major_group, major_note, subject_requirement, plan_count, duration_years,
                 tuition, province, COUNT(*) c
          FROM enrollment_plan GROUP BY exam_year, school_name, school_code, category, batch, enroll_type,
                 major_name, major_code, major_group, major_note, subject_requirement, plan_count,
                 duration_years, tuition, province HAVING c > 1) t""")
show("专业聚合表与源表专业数一致性",
     """SELECT (SELECT COUNT(*) FROM major_stats) stats_rows,
               (SELECT COUNT(DISTINCT major_name) FROM enrollment_plan) distinct_majors,
               (SELECT COALESCE(SUM(plan_total),0) FROM major_stats) plan_sum""")
show("用户登录邮箱重复/空值",
     """SELECT COUNT(*) total, COUNT(*) - COUNT(login_email) email_null,
               COUNT(login_email) - COUNT(DISTINCT login_email) dup_email_rows
        FROM (SELECT NULLIF(LOWER(TRIM(email)), '') login_email FROM sys_user) users_by_email""")
show("用户角色分布", """SELECT role, COUNT(*) FROM sys_user GROUP BY role""")
show("方案/志愿统计",
     """SELECT (SELECT COUNT(*) FROM volunteer_plan) plans,
               (SELECT COUNT(*) FROM volunteer_plan WHERE status='CONFIRMED') confirmed,
               (SELECT COUNT(*) FROM volunteer_item) items,
               (SELECT COUNT(*) FROM volunteer_item vi LEFT JOIN volunteer_plan p ON p.id=vi.plan_id
                WHERE p.id IS NULL) orphan_items""")

print("\n" + "=" * 70)
print("四、模型/聚合口径问题抽样")
print("=" * 70)
show("同一院校专业同一年多条记录（按最难/最容易门槛差异；广东 2024 抽样）",
     """SELECT COUNT(*) groups_total,
               SUM(CASE WHEN easiest >= 1.5 * hard THEN 1 ELSE 0 END) big_spread_groups
        FROM (
          SELECT school_name, major_name,
                 MAX(min_rank) easiest, MIN(min_rank) hard
          FROM major_admission_score
          WHERE province='广东' AND exam_year=2024 AND category='物理类' AND min_rank IS NOT NULL
          GROUP BY school_name, major_name
        ) t""")
show("同一院校专业同一年记录条数分布（广东 2024 物理类）",
     """SELECT cnt, COUNT(*) groups FROM (
          SELECT school_name, major_name, COUNT(*) cnt FROM major_admission_score
          WHERE province='广东' AND exam_year=2024 AND category='物理类' AND min_rank IS NOT NULL
          GROUP BY school_name, major_name) t GROUP BY cnt ORDER BY cnt""")

print("\n" + "=" * 70)
print("五、索引与表大小")
print("=" * 70)
cur.execute("""SELECT table_name, index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index)
               FROM information_schema.statistics WHERE table_schema='gaokao'
               AND table_name IN ('major_admission_score','enrollment_plan','score_ranking')
               GROUP BY table_name, index_name ORDER BY table_name, index_name""")
for r in cur.fetchall():
    print("   ", r)

cur.close()
conn.close()
print("\n完成")
