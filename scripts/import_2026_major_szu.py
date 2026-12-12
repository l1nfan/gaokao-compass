# -*- coding: utf-8 -*-
"""导入深圳大学 2026 年广东省普通类分专业录取数据（公开部分）。

数据源：深圳大学本科招生网《深圳大学2026年普高本科录取公告》附件
https://zs.szu.edu.cn/info/1032/7702.htm
该公告附件包含“深圳大学2026年广东省录取情况·普通历史类/普通物理类”，
是院校官网公开的专业级最低分/最低排位；省考试院统一公开的数据只到专业组。

实录人数是分组汇总，先运行 import_gd2026.py --apply 建立对应投档组。
用法：
  python scripts/import_2026_major_szu.py --pdf <附件PDF>
  python scripts/import_2026_major_szu.py --pdf <附件PDF> --apply
"""
import argparse
import os
import re
import sys
from collections import Counter

from data_config import lock_dataset, mark_coverage, merge_supplement, publish_version, refresh_transaction
from ranking_data import sync_score_options

EXPECTED = {"物理类": 105, "历史类": 40}
EXPECTED_GROUPS = {"物理类": (31, 3559), "历史类": (8, 1187)}
SOURCE = "https://zs.szu.edu.cn/info/1032/7702.htm"
SCHOOL_CODE = "10590"
# 旧版遇到含水印的组号沿用了前一组。仅更正原件中同专业、同分、同位次的旧记录。
LEGACY_GROUPS = {205: 207, 242: 222, 237: 221, 236: 228}
BASE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_PDF = os.path.join(BASE_DIR, ".work", "tmp", "gd2026", "szu_2026_2.pdf")
WATERMARK_CHARS = set("深圳大学")


def clean_text(value):
    parts = [p.strip() for p in str(value or "").splitlines() if p.strip()]
    if len(parts) > 1 and all(set(p) <= WATERMARK_CHARS for p in parts[:-1]):
        return parts[-1]
    return "".join(parts).strip()


def num(value):
    digits = re.sub(r"\D", "", str(value or ""))
    return int(digits) if digits else None


def parse_pdf(path):
    """每个合并的录取人数格只出现一次。该数属于专业组，不能写进首个专业。"""
    import pdfplumber
    records = []
    with pdfplumber.open(path) as pdf:
        current_category = current_note = None
        for pi, page in enumerate(pdf.pages, 1):
            # 旋转文字是水印，保留表格线、横排正文和跨页沿用的表头。
            page = page.filter(lambda obj: obj["object_type"] != "char" or obj["matrix"][1] == 0)
            current_group = None
            for table in page.extract_tables():
                for row in table:
                    if not row or len(row) < 10:
                        continue
                    first = clean_text(row[0])
                    # 同一页可能包含“普通类 / 中外合作 / 地方专项”多个小表
                    if "深圳大学2026年广东省录取情况" in first:
                        if "普通历史类" in first:
                            current_category = "历史类"
                        elif "普通物理类" in first:
                            current_category = "物理类"
                        current_note = ("中外合作办学" if "中外合作" in first
                                        else "地方专项" if "地方专项" in first else None)
                        current_group = None
                        continue
                    if re.fullmatch(r"\d{3}", first):
                        current_group = int(first)
                    elif first and "专业组" not in first:
                        raise ValueError(f"第 {pi} 页无法识别的专业组 {first!r}")
                    major = clean_text(row[2])
                    college = clean_text(row[1])
                    min_score = num(row[6])
                    min_rank = num(row[9])
                    if "专业组" in major or "招生专业" in major:
                        continue
                    if current_category is None or current_group is None or not major or not min_score or not min_rank:
                        raise ValueError(f"第 {pi} 页缺少科类、组号、专业、分数或位次 {row}")
                    enroll = num(row[3])
                    records.append((current_category, current_group, college, major, enroll,
                                    min_score, min_rank, current_note))
    return records


def validate_records(records):
    counts = Counter(row[0] for row in records)
    if counts != EXPECTED:
        raise ValueError(f"深圳大学 2026 附件数量异常 {dict(counts)}，预期 {EXPECTED}")
    keys = {(category, group, major) for category, group, _, major, _, _, _, _ in records}
    if len(keys) != len(records) or any(not 1 <= row[5] <= 750 or row[6] < 1 for row in records):
        raise ValueError("深圳大学录取明细重复或分数、位次异常")
    counts_by_group = {}
    for category, group, _, _, count, *_ in records:
        key = (category, group)
        if key not in counts_by_group:
            if not count or count < 0:
                raise ValueError(f"专业组 {key} 缺少录取人数")
            counts_by_group[key] = count
        elif count is not None:
            raise ValueError(f"专业组 {key} 出现多次录取人数，请核对合并单元格及组号")
    for category, expected in EXPECTED_GROUPS.items():
        totals = [n for (c, _), n in counts_by_group.items() if c == category]
        if (len(totals), sum(totals)) != expected:
            raise ValueError(f"{category} 专业组数或录取人数异常，预期 {expected}")
    return counts_by_group


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--pdf", default=DEFAULT_PDF)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    if not os.path.exists(args.pdf):
        raise SystemExit(f"未找到 PDF：{args.pdf}")
    records = parse_pdf(args.pdf)
    groups = validate_records(records)
    print(f"解析专业 {len(records)} 行，{len(groups)} 个专业组录取 {sum(groups.values())} 人")
    for category in ("物理类", "历史类"):
        rows = [r for r in records if r[0] == category]
        print(f"  {category}: {len(rows)} 行")
        for r in rows[:3]:
            print("   ", r)
    if not args.apply:
        print("[dry-run] 未写库；确认后加 --apply")
        return

    from data_config import record_import
    with refresh_transaction() as cur:
        save_records(cur, records)
        record_import(cur, "major_score", SOURCE, args.pdf, len(records),
                      f"广东 2026 深圳大学分专业录取及 {len(groups)} 个专业组实录人数")
    print("写入完成：", EXPECTED)


def save_records(cur, records):
    groups = validate_records(records)
    lock_dataset(cur)
    cur.execute("""SELECT id,category,major_group,enroll_count FROM school_admission_score
                   WHERE exam_year=2026 AND province='广东' AND batch='本科批' AND school_code=%s""",
                (SCHOOL_CODE,))
    matched = {}
    for row_id, category, group, count in cur.fetchall():
        key = (category, num(group))
        if key in groups:
            if key in matched:
                raise ValueError(f"深圳大学投档记录重复 {key}")
            matched[key] = (row_id, count)
    if groups.keys() - matched.keys():
        raise ValueError(f"深圳大学投档组不完整，请先补齐广东投档表 {groups.keys() - matched.keys()}")
    updates = [(groups[k], row_id) for k, (row_id, count) in matched.items() if count != groups[k]]
    if updates:
        cur.executemany("UPDATE school_admission_score SET enroll_count=%s WHERE id=%s", updates)

    # 保留原有主键、专业代码、选科要求及其他来源补充的人数。只清除可核对的旧版组汇总值。
    cur.execute("""SELECT id,category,major_group,major_name,min_score,min_rank,enroll_count
                   FROM major_admission_score WHERE exam_year=2026 AND province='广东'
                   AND batch='本科批' AND school_name='深圳大学'""")
    existing = {}
    for row_id, category, group, major, score, rank, count in cur.fetchall():
        key = (category, num(group), major, score, rank)
        if key in existing:
            raise ValueError(f"深圳大学专业录取记录重复 {key}")
        existing[key] = (row_id, count)
    # 仅旧版导入同时存在这批错组和误存的合计。修复后不再触碰另行核验的专业人数。
    legacy_import = any((cat, LEGACY_GROUPS[group], major, score, rank) in existing
                        for cat, group, _, major, _, score, rank, _ in records if group in LEGACY_GROUPS)
    payload = []
    for category, group, _, major, group_count, score, rank, note in records:
        actual = existing.get((category, group, major, score, rank))
        old = existing.get((category, LEGACY_GROUPS[group], major, score, rank)) if group in LEGACY_GROUPS else None
        if old and actual:
            raise ValueError(f"{category} {major} 的旧组、正确组同时存在，请核对")
        if old:
            cur.execute("UPDATE major_admission_score SET major_group=%s WHERE id=%s", (f"（{group}）", old[0]))
        previous = old or actual
        if legacy_import and previous and group_count is not None and previous[1] == group_count:
            cur.execute("UPDATE major_admission_score SET enroll_count=NULL WHERE id=%s", (previous[0],))
        payload.append((2026, "深圳大学", SCHOOL_CODE, category, "本科批", major, None,
                        f"（{group}）", note, None, None, score, rank, "广东", "公办", 0, 0, "广东"))
    merge_supplement(cur, "major_admission_score", """
        exam_year school_name school_code category batch major_name major_code
        major_group major_note subject_requirement enroll_count min_score min_rank
        school_province school_nature is_985 is_211 province
        """, payload, {"province": "广东", "exam_year": 2026, "school_name": "深圳大学", "batch": "本科批"},
        "category major_group major_name", "min_score min_rank")
    sync_score_options(cur, "广东", 2026, apply=True)
    mark_coverage(cur, "广东", 2026, EXPECTED, "major_score", "PARTIAL", "已核对深圳大学等已收录院校的分专业录取，仍有缺口")
    publish_version(cur)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
