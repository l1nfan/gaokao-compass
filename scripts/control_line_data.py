"""按省、年、计划类型补录控制线。只写独立表和导入记录，不改写分段与位次。"""
from data_config import lock_dataset, publish_version, record_import, refresh_transaction


def supplement(cur, province, year, rows):
    if (not rows or any(row[:2] != (province, year) for row in rows)
            or len({row[:5] for row in rows}) != len(rows)):
        raise ValueError(f"{province} {year} 控制线范围或业务键异常")
    cur.execute("""SELECT province,exam_year,category,batch,plan_type,control_line
                   FROM official_control_line WHERE province=%s AND exam_year=%s""", (province, year))
    existing = {row[:5]: row[5] for row in cur.fetchall()}
    missing = []
    for row in rows:
        if row[:5] not in existing:
            missing.append(row)
        elif existing[row[:5]] != row[5]:
            raise ValueError(f"已收录的控制线与原件有冲突 {row[:5]}")
    if missing:
        cur.executemany("""INSERT INTO official_control_line
            (province,exam_year,category,batch,plan_type,control_line,source_url)
            VALUES (%s,%s,%s,%s,%s,%s,%s)""", missing)
        if cur.rowcount != len(missing):
            raise ValueError(f"{year} 实际写入控制线数量与预期不符")
    return len(missing)


def publish(province, by_year, files, note):
    with refresh_transaction() as cur:
        lock_dataset(cur)
        changes = {year: supplement(cur, province, year, rows) for year, rows in by_year.items()}
        if any(changes.values()):
            publish_version(cur)
            for year, n in changes.items():
                if n:
                    record_import(cur, "control_line", by_year[year][0][-1], files[year], n,
                                  f"{province} {year} 年{note}")
    print("已补充", changes)
