"""数据导入、修复和统计脚本共用配置。进程环境变量优先于 fyp-server/.env。"""
import hashlib
import os
from contextlib import contextmanager
from pathlib import Path
from uuid import uuid4

import pymysql

ROOT = Path(__file__).resolve().parents[1]


def mysql_settings(env_file=ROOT / "fyp-server" / ".env"):
    config = {}
    if env_file.is_file():
        for line in env_file.read_text(encoding="utf-8-sig").splitlines():
            key, sep, value = line.partition("=")
            if sep and key.strip().startswith("MYSQL_"):
                value = value.strip()
                if len(value) >= 2 and value[0] in "\"'" and value[-1] == value[0]:
                    value = value[1:-1]
                config[key.strip()] = value
    config.update(os.environ)
    return dict(host=config.get("MYSQL_HOST", "127.0.0.1"),
                port=int(config.get("MYSQL_PORT", "3306")),
                user=config.get("MYSQL_USER", "root"),
                password=config.get("MYSQL_PASSWORD", ""),
                database=config.get("MYSQL_DB", "gaokao"),
                charset="utf8mb4")


def open_database(**options):
    return pymysql.connect(**{**mysql_settings(), **options})


def lock_dataset(cur):
    """协调并发发布，和管理后台统计重建使用同一把行锁。"""
    cur.execute("SELECT config_value FROM sys_config WHERE config_key='data.version' FOR UPDATE")
    if not cur.fetchone():
        raise RuntimeError("缺少 data.version，请先升级数据库结构")


def publish_version(cur):
    """与数据变更一起提交，缓存按版本自动切换。"""
    cur.execute("UPDATE sys_config SET config_value=%s WHERE config_key='data.version'", (uuid4().hex,))
    if cur.rowcount != 1:
        raise RuntimeError("无法发布数据版本，请检查数据库迁移")


def record_import(cur, dataset, source_url, file_path, row_count, note):
    digest = hashlib.sha256()
    with Path(file_path).open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    cur.execute("""INSERT INTO data_import_log
        (dataset,source_url,source_sha256,row_count,note,data_version)
        SELECT %s,%s,%s,%s,%s,config_value FROM sys_config WHERE config_key='data.version'""",
        (dataset, source_url, digest.hexdigest(), row_count, note))
    if cur.rowcount != 1:
        raise RuntimeError("导入凭证写入失败")


def mark_coverage(cur, province, year, categories, dataset, status, note):
    """更新这次导入涉及的覆盖信息，保留其他省份、年份、科类、数据类型。"""
    for category in categories:
        cur.execute("""INSERT INTO dataset_coverage
            (province, exam_year, category, dataset, status, source_note)
            VALUES (%s,%s,%s,%s,%s,%s)
            ON DUPLICATE KEY UPDATE
                source_note=IF(status='COMPLETE', source_note, %s),
                status=IF(status='COMPLETE', status, %s)""",
                    (province, year, category, dataset, status, note, note, status))


def merge_supplement(cur, table, columns, rows, scope, keys, fields):
    """小批次公开附件按业务键对齐，只更新附件提供的字段。调用方已持有数据发布锁。

    表名、列名和范围列来自导入器常量，外部数据一律使用绑定参数。
    """
    if not rows:
        raise ValueError(f"{table} 补录明细为空")
    columns, keys, fields = columns.split(), keys.split(), fields.split()

    def identity(values):
        return tuple(str(v) if v is not None else None for v in values)

    incoming = {}
    for row in rows:
        item = dict(zip(columns, row, strict=True))
        key = identity(item[k] for k in keys)
        if key in incoming or any(str(item[k]) != str(v) for k, v in scope.items()):
            raise ValueError(f"{table} 源数据重复或超出补录范围")
        incoming[key] = (row, [item[k] for k in fields])

    where = " AND ".join(f"{k}=%s" for k in scope)
    cur.execute(f"SELECT id,{','.join(keys + fields)} FROM {table} WHERE {where}", tuple(scope.values()))
    updates, matched = [], set()
    for row_id, *old in cur.fetchall():
        key = identity(old[:len(keys)])
        if key not in incoming:
            continue
        if key in matched:
            raise ValueError(f"{table} 已有多条匹配记录，无法安全补录")
        matched.add(key)
        previous = old[len(keys):]
        values = [val if val is not None else prev for val, prev in zip(incoming[key][1], previous)]
        if values != previous:
            updates.append((*values, row_id))
    if updates:
        assignments = ",".join(f"{k}=%s" for k in fields)
        cur.executemany(f"UPDATE {table} SET {assignments} WHERE id=%s", updates)
    additions = [row for key, (row, _) in incoming.items() if key not in matched]
    if additions:
        params = ",".join(["%s"] * len(columns))
        cur.executemany(f"INSERT INTO {table} ({','.join(columns)}) VALUES ({params})", additions)
        if cur.rowcount != len(additions):
            raise ValueError(f"{table} 写入数量与预期不一致")


@contextmanager
def refresh_transaction(**options):
    """数据与版本信息一起提交。事务内不得执行会隐式提交的 DDL。"""
    with open_database(autocommit=False, **options) as conn:
        try:
            with conn.cursor() as cur:
                yield cur
            conn.commit()
        except Exception:
            conn.rollback()
            raise
