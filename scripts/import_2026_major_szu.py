# -*- coding: utf-8 -*-
"""导入深圳大学 2026 年广东省普通类分专业录取数据（公开部分）。

数据源：深圳大学本科招生网《深圳大学2026年普高本科录取公告》附件
https://zs.szu.edu.cn/info/1032/7702.htm
该公告附件包含“深圳大学2026年广东省录取情况·普通历史类/普通物理类”，
是院校官网公开的专业级最低分/最低排位；省考试院统一公开的数据只到专业组。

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
BASE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_PDF = os.path.join(BASE_DIR, ".workbuddy", "tmp", "gd2026", "szu_2026_2.pdf")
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
    """返回 [(category, group, college, major, enroll, min_score, min_rank, note)]。"""
    import pdfplumber
    records = []
    with pdfplumber.open(path) as pdf:
        for pi, page in enumerate(pdf.pages, 1):
            text = page.extract_text() or ""
            fallback_category = None
            if "普通历史类" in text and "普通物理类" not in text:
                fallback_category = "历史类"
            elif "普通物理类" in text and "普通历史类" not in text:
                fallback_category = "物理类"
            elif pi == 3:
                fallback_category = "物理类"
            current_category = fallback_category
            current_note = None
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
                    group = num(row[0])
                    if group is not None and len(str(row[0]).strip()) == 3:
                        current_group = group
                    major = clean_text(row[2])
                    college = clean_text(row[1])
                    min_score = num(row[6])
                    min_rank = num(row[9])
                    if current_category is None or current_group is None or not major or not min_score or not min_rank:
                        continue
                    # 跳过表头/标题/汇总行
                    if "专业组" in major or "招生专业" in major:
                        continue
                    enroll = num(row[3])
                    records.append((current_category, current_group, college, major, enroll,
                                    min_score, min_rank, current_note))
    return records


def validate_records(records):
    counts = Counter(row[0] for row in records)
    if counts != EXPECTED:
        raise ValueError(f"深圳大学 2026 附件数量异常 {dict(counts)}，预期 {EXPECTED}")
    keys = {(category, group, major, note) for category, group, _, major, _, _, _, note in records}
    if len(keys) != len(records) or any(not 1 <= row[5] <= 750 or row[6] < 1 for row in records):
        raise ValueError("深圳大学录取明细重复或分数、位次异常")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--pdf", default=DEFAULT_PDF)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    if not os.path.exists(args.pdf):
        raise SystemExit(f"未找到 PDF：{args.pdf}")
    records = parse_pdf(args.pdf)
    validate_records(records)
    print("解析专业行：", len(records))
    for category in ("物理类", "历史类"):
        rows = [r for r in records if r[0] == category]
        print(f"  {category}: {len(rows)} 行")
        for r in rows[:3]:
            print("   ", r)
    if not args.apply:
        print("[dry-run] 未写库；确认后加 --apply")
        return

    with refresh_transaction() as cur:
        save_records(cur, records)
    print("写入完成：", EXPECTED)


def save_records(cur, records):
    validate_records(records)
    lock_dataset(cur)
    cur.execute("""SELECT school_code FROM school_admission_score
                   WHERE exam_year=2026 AND province='广东' AND school_name='深圳大学' LIMIT 1""")
    row = cur.fetchone()
    school_code = row[0] if row else "10590"
    payload = []
    for category, group, college, major, enroll, score, rank, note in records:
        payload.append((2026, "深圳大学", school_code, category, "本科批", major, None,
                        f"（{group}）", note, None, enroll, score, rank, "广东", "公办", 0, 0, "广东"))
    merge_supplement(cur, "major_admission_score", """
        exam_year school_name school_code category batch major_name major_code
        major_group major_note subject_requirement enroll_count min_score min_rank
        school_province school_nature is_985 is_211 province
        """, payload, {"province": "广东", "exam_year": 2026, "school_name": "深圳大学", "batch": "本科批"},
        "category major_group major_name major_note", "enroll_count min_score min_rank")
    sync_score_options(cur, "广东", 2026, apply=True)
    mark_coverage(cur, "广东", 2026, EXPECTED, "major_score", "PARTIAL", "已补深圳大学公开专业录取数据，非全省样本")
    publish_version(cur)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
