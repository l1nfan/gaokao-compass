"""仅修复项目原始包 2022–25 已清洗数据中颠倒的生源省名，保留院校所在地、主键、用户数据。"""
import argparse

from data_config import lock_dataset, open_database, publish_version, record_import

# 每行分别为陕西和山西从 2022 至 2025 的归档行数。自备、混合或已补录的库须单独核对。
EXPECTED = {
    "score_ranking": ((1253, 2368, 1166, 1190), (443, 511, 485, 517)),
    "school_admission_score": ((2953, 2832, 3357, 3769), (4056, 4004, 3590, 7677)),
    "major_admission_score": ((21363, 20853, 23403, 12126), (17684, 30404, 30217, 21719)),
    "enrollment_plan": ((23549, 23700, 25781, 26759), (29894, 32138, 33487, 34132)),
}
SCOPE = "exam_year BETWEEN 2022 AND 2025 AND province IN ('陕西','山西')"
PROVINCES = ('陕西', '山西')


def detect(cur):
    directions = set()
    for table, expected in EXPECTED.items():
        cur.execute(f"SELECT province,exam_year,COUNT(*) FROM {table} WHERE {SCOPE} GROUP BY 1,2")
        counts = {(p, y): n for p, y, n in cur.fetchall()}
        actual = tuple(tuple(counts.get((p, y)) for y in range(2022, 2026)) for p in PROVINCES)
        if actual not in (expected, expected[::-1]):
            raise ValueError(f"{table} 行数不符合项目原始归档，停止自动修复")
        directions.add(actual == expected)
    # 山西 2025 普通本科物理 419，陕西 2023 理科一本 443、二本 336。
    cur.execute("""SELECT province,exam_year,category,batch,MAX(control_line)
                   FROM score_ranking WHERE """ + SCOPE + " GROUP BY 1,2,3,4")
    controls = {row[:4]: row[4] for row in cur.fetchall()}
    for key, sx, sh in [((2025,'物理类','本科批'),394,419), ((2023,'理科','本科一批'),443,480),
                        ((2023,'理科','本科二批'),336,396)]:
        observed = tuple(controls.get((p,)+key) for p in PROVINCES)
        if observed not in [(sx,sh),(sh,sx)]:
            raise ValueError("省控线不符，停止自动修复")
        directions.add(observed == (sx,sh))
    for table in ("school_admission_score", "major_admission_score", "enrollment_plan"):
        cur.execute(f"""SELECT DISTINCT province,school_code FROM {table} WHERE {SCOPE}
                    AND exam_year=2023 AND school_name='西安交通大学' AND category='理科'""")
        pairs = set(cur.fetchall())
        for code, expected in (("8002","陕西"),("2785","山西")):
            matches = [p for p,c in pairs if c == code]
            if len(matches) != 1:
                raise ValueError(f"{table} 缺少校码锚点")
            directions.add(matches[0] == expected)
    if len(directions) != 1:
        raise ValueError("各表省份方向不一致，请逐表核实")
    return directions.pop()


def repair(cur, apply):
    if apply:
        lock_dataset(cur)
    if detect(cur):
        print("陕西、山西方向正确，跳过")
        return
    print("已确认原始包生源省份反向")
    if not apply:
        return
    total = 0
    for table in EXPECTED:
        cur.execute(f"UPDATE {table} SET province=IF(province='山西','陕西','山西') WHERE {SCOPE}")
        total += cur.rowcount
    for table in ("dataset_coverage","score_filter_options","major_filter_options"):
        # 唯一键包含省份，事务内使用空闲的中间值，避免两省的相同键冲突。
        cur.execute(f"SELECT 1 FROM {table} WHERE province='__sx_tmp__' LIMIT 1")
        if cur.fetchone():
            raise ValueError("临时省份占用")
        for old,new in [('陕西','__sx_tmp__'),('山西','陕西'),('__sx_tmp__','山西')]:
            cur.execute(f"UPDATE {table} SET province=%s WHERE province=%s AND exam_year BETWEEN 2022 AND 2025",
                        (new,old))
    if not detect(cur):
        raise RuntimeError("省份校验失败")
    publish_version(cur)
    record_import(cur, "province_repair", "scripts/repair_province_codes.py", __file__, total,
                  "修正 2022–25 项目原始包四张明细表及关联筛选、覆盖表的陕西/山西生源编码")
    print("已核对", total, "条明细")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    with open_database(autocommit=False) as conn, conn.cursor() as cur:
        repair(cur, args.apply)
        if args.apply:
            conn.commit()
