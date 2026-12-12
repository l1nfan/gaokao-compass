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

依赖：pymysql、pypdfium2。先运行数据库增量升级，深大分组实录人数再由深大附件导入。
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
TMP_DIR = os.path.join(BASE_DIR, ".work", "tmp", "gd2026")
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
    "豫台联合培养", "中美人才培养", "预防医学", "医学护理类", "农学", "-联合培养",
}
CATEGORY_CONTROL = {
    "物理类": {"本科批": 425, "专科批": 200},
    "历史类": {"本科批": 440, "专科批": 200},
}
EXPECTED_SCHOOLS = {"物理类": 4248, "历史类": 1795}
# 从两份原表独立核对。零投档组仍有计划，无最低分、最低排位。
EXPECTED_TOTALS = {"物理类": (4250, 246816, 239161), "历史类": (1797, 75031, 74979)}
EXPECTED_BANDS = {"物理类": 600, "历史类": 570}
SCHOOL_COLUMNS = """
    exam_year school_name school_code category batch enroll_type major_group
    subject_requirement enroll_count min_score min_rank batch_line_diff
    school_province school_nature is_985 is_211 province plan_count filed_count
"""


def ensure_pdf(name):
    os.makedirs(TMP_DIR, exist_ok=True)
    path = os.path.join(TMP_DIR, name + ".pdf")
    if not os.path.exists(path):
        print("下载", OFFICIAL[name])
        urllib.request.urlretrieve(OFFICIAL[name], path)
    return path


def read_pdf_lines(path):
    """按 PDF 文本流读取。原件旋转水印单独成行，不会混入数字或校名。"""
    import pypdfium2 as pdf
    with pdf.PdfDocument(path) as doc:
        for number, page in enumerate(doc, 1):
            try:
                text = page.get_textpage()
                try:
                    lines = text.get_text_bounded().splitlines()
                finally:
                    text.close()
            finally:
                page.close()
            for line in lines:
                if line.strip():
                    yield number, line.strip()


def parse_segments(name, max_score):
    """直接读取本、专科人数及累计人数，缺段时停止，不用邻行推算。"""
    known = {}
    for page, line in read_pdf_lines(ensure_pdf(name)):
        m = re.fullmatch(r"(\d{3})(?:（含以上）)?\s+(\d+)\s+(\d+)\s+(\d+)\s+(\d+)", line)
        if not m:
            continue
        score, *counts = map(int, m.groups())
        if score in known or not 100 <= score <= max_score:
            raise ValueError(f"{name} 第 {page} 页重复或越界分数 {score}")
        known[score] = tuple(counts)
    missing = sorted(set(range(100, max_score + 1)) - known.keys())
    if missing:
        raise ValueError(f"{name} 缺少分数段 {missing}")
    return sorted(known.items(), reverse=True)


def parse_filing_line(line):
    m = re.fullmatch(r"(\d{5})\s+(.+?)\s+(\d{3})\s+(\d+)\s+(\d+)\s+(\d+|-)\s+(\d+|-)", line.strip())
    if not m:
        return None
    code, name, *fields = m.groups()
    return code, re.sub(r"\s+", "", name), *fields


def parse_toudang(name):
    result = []
    for page, line in read_pdf_lines(ensure_pdf(name)):
        cells = parse_filing_line(line)
        if cells:
            result.append(cells)
        elif re.match(r"^\d", line) and not re.fullmatch(r"\d+/\d+", line):
            raise ValueError(f"{name} 第 {page} 页投档行无法解析 {line}")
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
        return m.group(1).strip(), m.group(2).strip().lstrip("-")
    return cleaned, "普通类"


def load_university_map(cur):
    cur.execute("SELECT school_name, new_school_name, province, ownership, is_985, is_211 FROM university")
    result = {}
    for name, renamed, province, ownership, is985, is211 in cur.fetchall():
        result[name] = (province, ownership, int(is985 or 0), int(is211 or 0))
        if renamed:
            result.setdefault(renamed, result[name])
    # 新校名暂未收录时，用在粤投档表该代码最近的院校属性，不替换原件校名。
    cur.execute("""SELECT DISTINCT exam_year,school_code,school_province,school_nature,is_985,is_211
                   FROM school_admission_score WHERE province='广东' AND exam_year<=2026
                   AND school_code IS NOT NULL AND school_province<>'未知' ORDER BY exam_year DESC""")
    for _, code, province, nature, is985, is211 in cur.fetchall():
        result.setdefault(("code", code), (province, nature, is985, is211))
    # 2026 新增或更名且历史在粤样本没有代码的院校。只补所在地。
    for name, province in {
        "淄博职业技术大学": "山东", "广东江门南粤学院": "广东", "海南警察学院": "海南",
        "海南洛桑旅游大学": "海南", "河南工业职业技术大学": "河南", "山西医药学院": "山西",
        "大湾区大学": "广东", "新疆理工职业大学": "新疆", "朝阳师范学院": "辽宁",
        "芜湖职业技术大学": "安徽", "成都轻工职业技术大学": "四川", "长春职业技术大学": "吉林",
    }.items():
        result.setdefault(name, (province, None, 0, 0))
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


def build_school_rows(rows, category, university_map, batch="本科批", control_line=None):
    if control_line is None:
        control_line = CATEGORY_CONTROL.get(category, {}).get(batch)
    result = []
    for cells in rows:
        code, raw_name, group, plan_count, filed_count, min_score, min_rank = cells
        plan_count, filed_count = int(plan_count), int(filed_count)
        min_score = None if min_score == "-" else int(min_score)
        min_rank = None if min_rank == "-" else int(min_rank)
        if (plan_count < 0 or filed_count < 0
                or (filed_count == 0 and (min_score is not None or min_rank is not None))
                or (filed_count > 0 and (not min_score or not 1 <= min_score <= 750 or not min_rank or min_rank < 1))):
            raise ValueError(f"{category} {batch} 投档数或最低分位次异常 {cells}")
        school_name, enroll_type = split_school(raw_name)
        # 校方同年计划将揭阳校区列在广东工业大学名下，以单独招生代码区分。
        if code == "80003" and school_name == "广东工业大学(揭阳校区)":
            school_name = "广东工业大学"
        full_info = (university_map.get(school_name) or university_map.get(raw_name)
                     or university_map.get(("code", code)))
        if full_info is None:
            # 校区/合作办学等：去掉括号后缀后再查找
            base = re.sub(r"[（(].*$", "", school_name).strip()
            full_info = university_map.get(base)
        province, ownership, is985, is211 = full_info if full_info else ("未知", None, 0, 0)
        result.append((
            2026, school_name, code, category, batch, enroll_type,
            f"（{int(group):03d}）", None, None, min_score, min_rank,
            min_score - control_line if min_score is not None and control_line is not None else None,
            province, ownership, is985, is211, "广东", plan_count, filed_count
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
        from data_config import record_import
        with refresh_transaction() as cur:
            lock_dataset(cur)
            school_rows = build_and_check(admissions, score_rows, load_university_map(cur))
            save_rows(cur, score_rows, school_rows)
            for (category, scores, parsed), prefix in zip(summary, ("physics", "history"), strict=True):
                for dataset, suffix, count, note in (
                        ("ranking", "segments", scores * 2, f"本科、专科各 {scores} 个分数段"),
                        ("school_score", "toudang", parsed, f"本科批有效投档 {EXPECTED_SCHOOLS[category]} 组，另有 2 组零投档")):
                    name = f"{prefix}_{suffix}"
                    record_import(cur, dataset, OFFICIAL[name], ensure_pdf(name), count, f"广东 2026 {category} {note}")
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
    if Counter(row[3] for row in school_rows if row[-1]) != EXPECTED_SCHOOLS:
        raise ValueError(f"广东 2026 投档行数异常，预期 {EXPECTED_SCHOOLS}")
    for category, expected_totals in EXPECTED_TOTALS.items():
        scoped = [row for row in school_rows if row[3] == category]
        totals = (len(scoped), sum(row[-2] for row in scoped), sum(row[-1] for row in scoped))
        if totals != expected_totals:
            raise ValueError(f"{category} 组数、计划或投档总人数异常 {totals}，预期 {expected_totals}")
    if len({(row[2], row[3], row[6]) for row in school_rows}) != len(school_rows):
        raise ValueError("广东 2026 投档院校代码、科类和专业组重复")
    return school_rows


def save_rows(cur, score_rows, school_rows):
    merge_supplement(cur, "score_ranking", """
        exam_year category batch control_line score score_value segment_count
        cumulative_count rank_range historical_score province
        """, score_rows, {"province": "广东", "exam_year": 2026},
        "category batch score_value", "control_line segment_count cumulative_count rank_range")
    # 仅在第一次拆分旧版导入的投档人数时清空误存的实录数。其他批次、不同分数
    # 或已经独立登记的实录数原样保留。后续重跑时 filed_count 已有值。
    index = {(r[3], r[2], r[6]): r for r in school_rows}
    cur.execute("""SELECT id,category,school_code,major_group,min_score,min_rank,enroll_count,
                          plan_count,filed_count,enroll_type
                   FROM school_admission_score WHERE province='广东' AND exam_year=2026 AND batch='本科批'""")
    legacy, corrected_types = [], []
    for old in cur.fetchall():
        row = index.get(old[1:4])
        if not row:
            continue
        if old[7:9] == (None, None) and old[4:7] == (row[9], row[10], row[-1]) and row[-1]:
            legacy.append((old[0],))
        if old[9] == "普通类" and row[5] != "普通类":
            corrected_types.append((row[5], old[0]))
    if legacy:
        cur.executemany("UPDATE school_admission_score SET enroll_count=NULL WHERE id=%s", legacy)
    if corrected_types:
        cur.executemany("UPDATE school_admission_score SET enroll_type=%s WHERE id=%s", corrected_types)
    # 原件每科每校每组唯一。招生类型因水印误识别过，必须是可纠正字段。
    merge_supplement(cur, "school_admission_score", SCHOOL_COLUMNS, school_rows,
        {"province": "广东", "exam_year": 2026, "batch": "本科批"},
        "category school_code major_group", "plan_count filed_count min_score min_rank batch_line_diff")
    mark_coverage(cur, "广东", 2026, CATEGORY_CONTROL, "ranking", "COMPLETE", "普通类本科、专科一分一段和控制线")
    mark_coverage(cur, "广东", 2026, CATEGORY_CONTROL, "school_score", "PARTIAL",
                  "已核验普通类本科批投档，其他批次以实际收录为准")
    publish_version(cur)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
