# -*- coding: utf-8 -*-
"""重建查询筛选器预聚合表（数据导入/变更后执行）。

专业查询/录取检索页的省份、年份、科类、批次、选科要求选项从
major_filter_options / score_filter_options 读取，避免每次在 300 万行明细上
做 GROUP BY。导入或清洗数据后执行本脚本即可刷新。

用法：
  python scripts/refresh_filter_options.py
"""
import sys
import time

from data_config import lock_dataset, publish_version, refresh_transaction


def ensure_tables(cur):
    cur.execute("""CREATE TABLE IF NOT EXISTS major_filter_options (
      province VARCHAR(16) NOT NULL,
      exam_year SMALLINT UNSIGNED NOT NULL,
      dim VARCHAR(16) NOT NULL,
      value VARCHAR(255) NOT NULL,
      cnt INT UNSIGNED NOT NULL,
      PRIMARY KEY (province, exam_year, dim, value),
      KEY idx_dim_scope (dim, province, exam_year)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专业查询筛选器预聚合选项'""")
    cur.execute("""CREATE TABLE IF NOT EXISTS score_filter_options (
      province VARCHAR(16) NOT NULL,
      exam_year SMALLINT UNSIGNED NOT NULL,
      dim VARCHAR(16) NOT NULL,
      value VARCHAR(255) NOT NULL,
      cnt INT UNSIGNED NOT NULL,
      PRIMARY KEY (province, exam_year, dim, value),
      KEY idx_dim_scope (dim, province, exam_year)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='录取检索筛选器预聚合选项'""")


def refresh(cur, *, major=True, score=True):
    if major:
        cur.execute("DELETE FROM major_filter_options")
    if score:
        cur.execute("DELETE FROM score_filter_options")
    jobs = [
        ("major category", """INSERT INTO major_filter_options (province, exam_year, dim, value, cnt)
             SELECT province, exam_year, 'category', category, COUNT(*) FROM enrollment_plan
             WHERE category IS NOT NULL GROUP BY province, exam_year, category"""),
        ("major batch", """INSERT INTO major_filter_options (province, exam_year, dim, value, cnt)
             SELECT province, exam_year, 'batch', batch, COUNT(*) FROM enrollment_plan
             WHERE batch IS NOT NULL AND batch <> '' GROUP BY province, exam_year, batch"""),
        ("major subject", """INSERT INTO major_filter_options (province, exam_year, dim, value, cnt)
             SELECT province, exam_year, 'subject', subject_requirement, COUNT(*) FROM enrollment_plan
             WHERE subject_requirement IS NOT NULL AND subject_requirement <> ''
             GROUP BY province, exam_year, subject_requirement"""),
        ("score category", """INSERT INTO score_filter_options (province, exam_year, dim, value, cnt)
             SELECT province, exam_year, 'category', category, COUNT(*) FROM major_admission_score
             WHERE category IS NOT NULL GROUP BY province, exam_year, category"""),
        ("score batch", """INSERT INTO score_filter_options (province, exam_year, dim, value, cnt)
             SELECT province, exam_year, 'batch', batch, COUNT(*) FROM major_admission_score
             WHERE batch IS NOT NULL AND batch <> '' GROUP BY province, exam_year, batch""")
    ]
    for name, sql in jobs:
        if (name.startswith("major") and not major) or (name.startswith("score") and not score):
            continue
        started = time.time()
        cur.execute(sql)
        print(f"{name}: {cur.rowcount} rows, {time.time() - started:.1f}s")
    cur.execute("SELECT COUNT(*) FROM major_filter_options")
    print("major_filter_options:", cur.fetchone()[0])
    cur.execute("SELECT COUNT(*) FROM score_filter_options")
    print("score_filter_options:", cur.fetchone()[0])


def main():
    with refresh_transaction() as cur:
        ensure_tables(cur)
        lock_dataset(cur)
        refresh(cur)
        publish_version(cur)
    print("筛选器预聚合表已刷新")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
