"""修复缺失的一分一段区间下限，并同步广东 2026 录取筛选器。默认只读预览。"""
import argparse

from data_config import lock_dataset, open_database, publish_version
from ranking_data import score_value, sync_score_options


def repair(cur, *, apply=False):
    cur.execute("SELECT id, score FROM score_ranking WHERE score_value IS NULL")
    updates = []
    for row_id, score in cur.fetchall():
        value = score_value(score)
        if value is not None:
            updates.append((value, row_id))
    if apply and updates:
        cur.executemany("""UPDATE score_ranking SET score_value=%s
                           WHERE id=%s AND score_value IS NULL""", updates)
    changed = sync_score_options(cur, "广东", 2026, apply=apply)
    return len(updates), changed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="在同一个事务内提交两项修复")
    args = parser.parse_args()
    with open_database(autocommit=False) as conn:
        with conn.cursor() as cur:
            if args.apply:
                lock_dataset(cur)
            rows, filters = repair(cur, apply=args.apply)
            if args.apply and (rows or filters):
                publish_version(cur)
        if args.apply:
            conn.commit()
        print(f"{'已提交' if args.apply else '预览，未写入'}，分数段 {rows} 条，"
              f"广东 2026 录取筛选选项{'需同步' if filters and not args.apply else '已同步' if filters else '无变化'}")


if __name__ == "__main__":
    main()
