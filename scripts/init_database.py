"""按 fyp-server/.env 或 MYSQL_* 配置初始化新数据库。已有表时拒绝执行。"""
import re

import pymysql

from data_config import ROOT, mysql_settings, open_database


def schema_statements():
    """复用仓库中的建表与初值定义，不执行固定库名、切库或删表语句。"""
    for name in ("schema.sql", "schema_biz.sql"):
        sql = (ROOT / "db" / name).read_text(encoding="utf-8-sig")
        sql = "\n".join(line for line in sql.splitlines() if not line.lstrip().startswith("--"))
        for statement in re.split(r";\s*(?:\n|$)", sql):
            statement = statement.strip()
            if not statement or statement.startswith(("CREATE DATABASE ", "USE ", "DROP TABLE ")):
                continue
            if not statement.startswith(("CREATE TABLE ", "INSERT INTO sys_config ")):
                raise ValueError(f"{name} 含未识别的初始化语句，请检查表结构文件")
            yield statement


def main():
    statements = list(schema_statements())
    database = mysql_settings()["database"]
    with open_database(database=None, autocommit=True) as conn, conn.cursor() as cur:
        try:
            conn.select_db(database)
        except pymysql.err.OperationalError as exc:
            if exc.args[0] != 1049:  # Unknown database
                raise
            quoted = database.replace("`", "``")
            cur.execute(f"CREATE DATABASE `{quoted}` CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci")
            conn.select_db(database)
        cur.execute("SHOW TABLES")
        if cur.fetchone():
            raise SystemExit(f"已停止，{database} 中存在表。升级已有库请使用对应迁移脚本。")
        for sql in statements:
            cur.execute(sql)
        print(f"已初始化 {database} 的数据表、业务表和默认系统参数")


if __name__ == "__main__":
    main()
