# -*- coding: utf-8 -*-
"""
刷新专业聚合统计表 major_stats（enrollment_plan 的派生表）。

背景：专业检索在“无省份/年份等筛选条件”时需要在 329 万行明细上按专业分组，
      直接查询会退化为索引扫描 + 随机回表（实测 >60s）。
      本脚本把专业粒度的聚合结果预计算到 major_stats，页面查询变为毫秒级。

调用时机：
    1) 首次数据导入（import_data.py）之后；
    2) enrollment_plan 去重/重新导入之后（dedup_enrollment_plan.py 之后）。

用法：
    MYSQL_USER=root MYSQL_PASSWORD=xxx python refresh_major_stats.py
"""
import time

from data_config import lock_dataset, publish_version, refresh_transaction

CREATE_SQL = """
CREATE TABLE IF NOT EXISTS major_stats (
  major_name   VARCHAR(128) NOT NULL COMMENT '专业名称',
  school_count INT UNSIGNED NOT NULL COMMENT '开设院校数（全局去重）',
  plan_total   BIGINT UNSIGNED NOT NULL COMMENT '招生计划总数',
  avg_tuition  INT UNSIGNED DEFAULT NULL COMMENT '平均学费(元/年)',
  updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (major_name),
  KEY idx_school_count (school_count),
  KEY idx_plan_total (plan_total)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专业聚合统计（派生表）'
"""

INSERT_SQL = """
INSERT INTO major_stats (major_name, school_count, plan_total, avg_tuition)
SELECT major_name, COUNT(DISTINCT school_name), COALESCE(SUM(plan_count), 0), ROUND(AVG(tuition))
FROM enrollment_plan FORCE INDEX(PRIMARY)
GROUP BY major_name
"""


def rebuild_stats(cur):
    # 单独运行和首次导入共用事务内的 DML。
    cur.execute("DELETE FROM major_stats")
    cur.execute(INSERT_SQL)
    cur.execute("SELECT COUNT(*), COALESCE(SUM(plan_total), 0) FROM major_stats")
    majors, plan_total = cur.fetchone()
    if not majors:
        raise ValueError("招生计划为空，已取消统计重建")
    return majors, plan_total


def main():
    with refresh_transaction() as cur:
        cur.execute(CREATE_SQL)
        lock_dataset(cur)
        cur.execute("SELECT COUNT(*) FROM enrollment_plan")
        source_rows = cur.fetchone()[0]
        print(f"enrollment_plan 行数: {source_rows:,}")
        t0 = time.time()
        majors, plan_total = rebuild_stats(cur)
        publish_version(cur)
    print(f"major_stats 刷新完成: {majors:,} 个专业, 计划总数 {plan_total:,}, "
          f"耗时 {time.time() - t0:.1f}s")


if __name__ == "__main__":
    main()
