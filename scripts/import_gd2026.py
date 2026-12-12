# -*- coding: utf-8 -*-
"""导入广东省 2026 年普通类（物理/历史）数据。

数据来源（广东省教育考试院官方 PDF）：
- 2026 一分一段：https://eea.gd.gov.cn/gkmlpt/content/4/4916/mpost_4916165.html
- 2026 本科批投档：https://eea.gd.gov.cn/gkmlpt/content/4/4926/post_4926622.html
- 2026 控制线：https://eea.gd.gov.cn/ptgk/content/post_4915151.html

导入内容：
1. score_ranking：2026 广东物理/历史 本科批+专科批 一分一段（含控制线）
2. school_admission_score：2026 广东物理/历史 本科批 院校专业组投档线（官方投档表）
注意：官方本科批投档表为“院校专业组”粒度，不含每个专业，因此无法直接补
major_admission_score 的专业级录取分；推荐系统中的 2026 目标年仍使用 2023-2025
的专业录取数据做历史基准。

依赖：pymysql、pdfplumber
用法：
  python scripts/import_gd2026.py
  python scripts/import_gd2026.py --apply
"""
import argparse
import os
import re
import sys
import urllib.request
from collections import Counter

from data_config import lock_dataset, mark_coverage, merge_supplement, publish_version, refresh_transaction

BASE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TMP_DIR = os.path.join(BASE_DIR, ".workbuddy", "tmp", "gd2026")
OFFICIAL = {
    "physics_segments": "https://eea.gd.gov.cn/attachment/0/618/618126/4916165.pdf",
    "history_segments": "https://eea.gd.gov.cn/attachment/0/618/618107/4916165.pdf",
    "physics_toudang": "https://eea.gd.gov.cn/attachment/0/620/620025/4926622.pdf",
    "history_toudang": "https://eea.gd.gov.cn/attachment/0/620/620024/4926622.pdf",
}
SPECIAL_SUFFIXES = {
    "中外合作办学", "高校专项计划", "联合培养", "地方专项", "国际班",
    "校企联合培养", "学分互认", "协同培养", "本科预科班", "内地香港合作办学",
    "中美121双学位", "中外高水平大学生交流计划", "闽台联合培养", "少数民族班",
    "内地澳门合作办学", "内地澳门联合培养", "内地香港办学", "粤台联合培养",
}
CATEGORY_CONTROL = {
    "物理类": {"本科批": 425, "专科批": 200},
    "历史类": {"本科批": 440, "专科批": 200},
}
EXPECTED_SCHOOLS = {"物理类": 4108, "历史类": 1736}
EXPECTED_BANDS = {"物理类": 600, "历史类": 570}


def ensure_pdf(name):
    os.makedirs(TMP_DIR, exist_ok=True)
    path = os.path.join(TMP_DIR, name + ".pdf")
    if not os.path.exists(path):
        print("下载", OFFICIAL[name])
        urllib.request.urlretrieve(OFFICIAL[name], path)
    return path


def parse_segments(name, max_score):
    """返回 {score: (本科人数, 本科累计, 专科人数, 专科累计)}。"""
    import pdfplumber
    known = {}
    path = ensure_pdf(name)
    with pdfplumber.open(path) as pdf:
        for page in pdf.pages:
            for table in page.extract_tables():
                for row in table:
                    if not row or len(row) != 5:
                        continue
                    nums = [re.sub(r"\D", "", cell or "") for cell in row]
                    if not all(nums) or not nums[0].isdigit():
                        continue
                    m = re.match(r"(\d{1,3})", (row[0] or "").replace("\n", ""))
                    if not m:
                        continue
                    score = int(m.group(1))
                    known[score] = (int(nums[1]), int(nums[2]), int(nums[3]), int(nums[4]))
    missing = [s for s in range(max_score, 99, -1) if s not in known]
    # PDF 水印会导致个别行表格识别失败；用相邻已知累计人数补齐（这些行都是单行缺失）
    for score in missing:
        higher = [s for s in known if s > score]
        lower = [s for s in known if s < score]
        if not higher or not lower or min(higher) != score + 1 or max(lower) != score - 1:
            raise RuntimeError(f"{name} 缺少边界分数 {score}")
        previous = min(higher)
        following = max(lower)
        pb, pc, pz, pzc = known[previous]
        nb, nc, nz, nzc = known[following]
        bcum = nc - nb
        bseg = bcum - pc
        zcum = nzc - nz
        zseg = zcum - pzc
        if bseg < 0 or zseg < 0:
            raise RuntimeError(f"{name} 补齐失败 score={score}")
        known[score] = (bseg, bcum, zseg, zcum)
    rows = sorted(known.items(), key=lambda item: -item[0])
    if len(rows) != max_score - 99:
        raise RuntimeError(f"{name} 分数行数异常 {len(rows)}")
    return rows


def parse_toudang(name):
    import pdfplumber
    path = ensure_pdf(name)
    result = []
    with pdfplumber.open(path) as pdf:
        for page in pdf.pages:
            for table in page.extract_tables():
                for row in table:
                    if not row or len(row) != 7:
                        continue
                    cells = [str(cell or "").strip() for cell in row]
                    if not cells[0].isdigit() or not cells[2].isdigit():
                        continue
                    result.append(cells)
    return result


def clean_school_name(raw):
    """PDF 水印会在个别校名前插入“教/省/东”等单字和换行，清理掉。"""
    raw = (raw or "").strip()
    parts = [p.strip() for p in raw.splitlines() if p.strip()]
    if len(parts) > 1 and len(parts[-1]) > 1 and all(
            set(p) <= set("广东省教育考试院") for p in parts[:-1]):
        return parts[-1]
    return "".join(parts)


def split_school(raw):
    """拆出普通校名与特殊招生类型；保留“中国地质大学(北京)”这类合法括号校名。"""
    cleaned = clean_school_name(raw)
    m = re.match(r"^(.*?)[（(]([^（）()]+)[）)]\s*$", cleaned)
    if m and m.group(2).strip() in SPECIAL_SUFFIXES:
        return m.group(1).strip(), m.group(2).strip()
    return cleaned, "普通类"


def load_university_map(cur):
    cur.execute("SELECT school_name, province, ownership, is_985, is_211 FROM university")
    result = {}
    for name, province, ownership, is985, is211 in cur.fetchall():
        result[name] = (province, ownership, int(is985 or 0), int(is211 or 0))
    return result


def build_score_rows(rows, category):
    result = []
    for batch, seg_index, cum_index in (("本科批", 0, 1), ("专科批", 2, 3)):
        previous_cum = 0
        for score, values in rows:
            segment = values[seg_index]
            cumulative = values[cum_index]
            if cumulative != previous_cum + segment:
                raise ValueError(f"{category} {batch} {score} 分的累计人数不连续")
            start = previous_cum + 1 if segment else cumulative
            rank_range = f"{start}-{cumulative}"
            result.append((2026, category, batch, CATEGORY_CONTROL[category][batch],
                           str(score), score, segment, cumulative, rank_range, None, "广东"))
            previous_cum = cumulative
    return result


def num(text):
    digits = re.sub(r"\D", "", text or "")
    return int(digits) if digits else 0


def build_school_rows(rows, category, university_map):
    result = []
    for cells in rows:
        code, raw_name, group, plan_count, enroll_count, min_score, min_rank = cells
        if not num(min_score) or not num(min_rank) or not num(enroll_count):
            continue
        school_name, enroll_type = split_school(raw_name)
        full_info = university_map.get(school_name) or university_map.get(raw_name)
        if full_info is None:
            # 校区/合作办学等：去掉括号后缀后再查找
            base = re.sub(r"[（(].*$", "", school_name).strip()
            full_info = university_map.get(base)
        province, ownership, is985, is211 = full_info if full_info else ("未知", None, 0, 0)
        result.append((
            2026, school_name, num(code), category, "本科批", enroll_type,
            f"（{num(group):03d}）", None, num(enroll_count), num(min_score), num(min_rank),
            num(min_score) - CATEGORY_CONTROL[category]["本科批"],
            province, ownership, is985, is211, "广东"
        ))
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apply", action="store_true", help="实际写入数据库（默认 dry-run）")
    args = parser.parse_args()

    score_rows = []
    admissions = {}
    summary = []
    for category, seg_name, max_score, toudang_name in (
            ("物理类", "physics_segments", 699, "physics_toudang"),
            ("历史类", "history_segments", 669, "history_toudang")):
        segments = parse_segments(seg_name, max_score)
        toudang = parse_toudang(toudang_name)
        score_rows.extend(build_score_rows(segments, category))
        admissions[category] = toudang
        summary.append((category, len(segments), len(toudang)))

    if args.apply:
        with refresh_transaction() as cur:
            lock_dataset(cur)
            school_rows = build_and_check(admissions, score_rows, load_university_map(cur))
            save_rows(cur, score_rows, school_rows)
    else:
        school_rows = build_and_check(admissions, score_rows, {})
    print("解析结果：")
    for category, scores, parsed in summary:
        print(f"  {category}: 一分一段 {scores} 个分数段，投档表解析 {parsed} 行，有效投档 {EXPECTED_SCHOOLS[category]} 行")
    print(f"score_ranking: {len(score_rows)} 行")
    print(f"school_admission_score: {len(school_rows)} 行")

    if not args.apply:
        print("\n[dry-run] 未写入数据库。确认无误后执行 --apply")
    else:
        print("写入完成")


def build_and_check(admissions, score_rows, university_map):
    school_rows = []
    for category, rows in admissions.items():
        school_rows.extend(build_school_rows(rows, category, university_map))
    expected = {(c, b): EXPECTED_BANDS[c] for c, batches in CATEGORY_CONTROL.items() for b in batches}
    if Counter((row[1], row[2]) for row in score_rows) != expected:
        raise ValueError("广东 2026 一分一段科类、批次或数量异常")
    if Counter(row[3] for row in school_rows) != EXPECTED_SCHOOLS:
        raise ValueError(f"广东 2026 投档行数异常，预期 {EXPECTED_SCHOOLS}")
    if len({(row[2], row[3], row[6]) for row in school_rows}) != len(school_rows):
        raise ValueError("广东 2026 投档院校代码、科类和专业组重复")
    return school_rows


def save_rows(cur, score_rows, school_rows):
    merge_supplement(cur, "score_ranking", """
        exam_year category batch control_line score score_value segment_count
        cumulative_count rank_range historical_score province
        """, score_rows, {"province": "广东", "exam_year": 2026},
        "category batch score_value", "control_line segment_count cumulative_count rank_range")
    merge_supplement(cur, "school_admission_score", """
        exam_year school_name school_code category batch enroll_type major_group
        subject_requirement enroll_count min_score min_rank batch_line_diff
        school_province school_nature is_985 is_211 province
        """, school_rows, {"province": "广东", "exam_year": 2026, "batch": "本科批"},
        "category school_code major_group enroll_type", "enroll_count min_score min_rank batch_line_diff")
    mark_coverage(cur, "广东", 2026, CATEGORY_CONTROL, "ranking", "COMPLETE", "普通类本科、专科一分一段和控制线")
    mark_coverage(cur, "广东", 2026, CATEGORY_CONTROL, "school_score", "PARTIAL", "仅普通类本科批院校专业组投档")
    publish_version(cur)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
