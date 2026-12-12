"""为本机演示库补齐空邮箱或升级旧演示地址，默认只预览。"""
import argparse

from data_config import mysql_settings, open_database


def migrate(cursor, apply=False):
    cursor.execute(
        """SELECT id, role, username, email FROM sys_user
           WHERE email IS NULL OR TRIM(email) = ''
              OR (role = 'ADMIN' AND email = 'admin@example.invalid')
              OR email = CONCAT('user-', id, '@example.invalid')
           ORDER BY id"""
        + (" FOR UPDATE" if apply else "")
    )
    candidates = cursor.fetchall()
    for user_id, role, username, old_email in candidates:
        email = f"{username}@example.com"
        cursor.execute("SELECT id FROM sys_user WHERE email = %s", (email,))
        if cursor.fetchone():
            raise RuntimeError(f"{email} 已被使用，停止迁移")
        print(f"ID {user_id} ({role}) -> {email}")
        if apply:
            cursor.execute(
                "UPDATE sys_user SET email = %s WHERE id = %s AND email <=> %s",
                (email, user_id, old_email),
            )
            if cursor.rowcount != 1:
                raise RuntimeError(f"账号 {user_id} 已变更，停止迁移")
    return len(candidates)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="在本机演示库中写入地址")
    args = parser.parse_args()
    settings = mysql_settings()
    if settings["host"] not in {"127.0.0.1", "localhost", "::1"}:
        parser.error("只允许迁移本机演示库")
    print("数据库", settings["database"])
    with open_database(autocommit=False) as conn:
        try:
            with conn.cursor() as cursor:
                count = migrate(cursor, args.apply)
            if args.apply:
                conn.commit()
                print(f"已更新 {count} 个演示邮箱")
            else:
                conn.rollback()
                print(f"预览 {count} 个演示邮箱，确认后加 --apply 写入")
        except Exception:
            conn.rollback()
            raise


if __name__ == "__main__":
    main()
