"""业务表增量升级，默认预览。仅对已确认导入项目原始全量包的库使用 --original-dataset。"""
import argparse
import re
from uuid import uuid4

from data_config import mysql_settings, open_database, publish_version
from init_database import schema_statements

FIELDS = {
    "school_admission_score": "plan_count filed_count",
    "sys_user": "temporary_password_expires_at",
    "volunteer_plan": "subject_choice student_user_id model_version data_version evaluated_at",
    "volunteer_item": "major_code enroll_type major_note eligibility eligibility_note reference_only history_scope evaluation_reason",
}
SOURCES = {"plan": "enrollment_plan", "major_score": "major_admission_score",
           "school_score": "school_admission_score", "ranking": "score_ranking"}


def pending_changes(cur):
    cur.execute("SELECT TABLE_NAME,COLUMN_NAME FROM information_schema.columns WHERE table_schema=DATABASE()")
    columns = set(cur.fetchall())
    ddl = {}
    for sql in schema_statements():
        match = re.match(r"CREATE TABLE (?:IF NOT EXISTS )?(\w+)", sql)
        if match:
            ddl[match[1]] = sql
    for table, fields in FIELDS.items():
        if (table, "id") not in columns:
            raise ValueError(f"缺少基础表 {table}，新库请使用 init_database.py")
        additions = []
        for field in fields.split():
            if (table, field) not in columns:
                definition = next(line.strip().rstrip(",") for line in ddl[table].splitlines()
                                  if line.strip().startswith(field + " "))
                additions.append(f"ADD COLUMN {definition}")
        if additions:
            yield f"ALTER TABLE {table} " + ", ".join(additions)
    for table in ("dataset_coverage", "admission_mapping", "data_import_log", "admission_rank_estimate",
                  "official_control_line"):
        if not any(name == table for name, _ in columns):
            yield ddl[table]


def seed_coverage(cur, original):
    count = 0
    for key, table in SOURCES.items():
        cur.execute(f"SELECT DISTINCT province,exam_year,category FROM {table}")
        for province, year, category in cur.fetchall():
            status, note = "UNKNOWN", "历史导入，数据范围待确认"
            if original and 2022 <= year <= 2025:
                note = "项目历史归档，未逐批次核验"
            elif original and province == "广东" and year == 2026 and category in ("物理类", "历史类"):
                status, note = {
                    "major_score": ("PARTIAL", "部分院校公开专业录取数据"),
                    "school_score": ("PARTIAL", "已收录部分批次专业组投档"),
                    "ranking": ("UNKNOWN", "普通类本科、专科分段待核验"),
                }.get(key, (status, note))
            cur.execute("""INSERT INTO dataset_coverage
                    (province,exam_year,category,dataset,status,source_note) VALUES(%s,%s,%s,%s,%s,%s)
                    ON DUPLICATE KEY UPDATE
                    source_note=IF(status='UNKNOWN' AND %s<>'UNKNOWN',%s,source_note),
                    status=IF(status='UNKNOWN',%s,status)""",
                        (province, year, category, key, status, note, status, note, status))
            count += cur.rowcount
    # 旧版把归档文件行数当成招生覆盖率，仅撤回由旧程序自动加上的完整标记。
    cur.execute("""UPDATE dataset_coverage SET status='UNKNOWN',source_note='历史归档，未逐批次核验'
                   WHERE exam_year BETWEEN 2022 AND 2025 AND status='COMPLETE'
                   AND source_note IN ('项目历史全量包','school_admission_score_ds',
                     'major_admission_score_ds','enrollment_plan_ds','score_ranking_ds')""")
    count += cur.rowcount
    return count


def migrate(apply=False, original=False):
    with open_database(autocommit=False) as db, db.cursor() as cur:
        changes = list(pending_changes(cur))
        print(f"目标库 {mysql_settings()['database']}，结构更新 {len(changes)} 项")
        for sql in changes:
            print(sql)
        if not apply:
            print("预览完成。--apply 会补齐缺失的数据版本和覆盖记录，只补缺失值或已确认范围的 UNKNOWN 记录。")
            return
        # MySQL DDL 隐式提交。每次执行先检查列与表，允许中断后重试。
        for sql in changes:
            cur.execute(sql)
        version = uuid4().hex
        cur.execute("""INSERT INTO sys_config(config_key,config_value,description)
                VALUES('data.version', %s,'导入版本，由数据维护脚本管理')
                ON DUPLICATE KEY UPDATE config_value=IF(config_value='', %s, config_value)""",
                    (version, version))
        count = seed_coverage(cur, original)
        if count:
            publish_version(cur)
        db.commit()
        print(f"覆盖元数据受影响行数 {count}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="向目标库添加缺失字段及元数据")
    parser.add_argument("--original-dataset", action="store_true", help="确认已有项目历史全量包及对应的广东增补数据")
    args = parser.parse_args()
    migrate(args.apply, args.original_dataset)
