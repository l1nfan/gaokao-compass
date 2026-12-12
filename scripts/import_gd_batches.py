"""广东省教育考试院 2026 普通类专科及提前批首次投档。预览只解析附件，--apply 按组更新。"""
import argparse
import csv
import hashlib
import re
from collections import defaultdict
from pathlib import Path
from urllib.request import urlopen

from data_config import lock_dataset, mark_coverage, merge_supplement, publish_version, record_import, refresh_transaction
from import_gd2026 import TMP_DIR, SCHOOL_COLUMNS, build_school_rows, load_university_map
from import_data import PROVINCE_MAP

DIRECTORY_URL = "https://www.moe.gov.cn/jyb_xxgk/s5743/s5744/A03/202606/W020260618416094865984.xls"
DIRECTORY_HASH = "29c40f083b639888e429cf40b68f9a75782d1ce81131c99aabca65b65b36eaea"


def directory():
    """只按教育部原名核对未收录的院校，不把学校标识码等同于本省的招考代码。"""
    import xlrd
    path = Path(TMP_DIR) / DIRECTORY_URL.rsplit("/", 1)[1]
    if not path.is_file():
        with urlopen(DIRECTORY_URL, timeout=30) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != DIRECTORY_HASH:
            raise ValueError("教育部原件已更改")
        path.write_bytes(data)
    if hashlib.sha256(path.read_bytes()).hexdigest() != DIRECTORY_HASH:
        raise ValueError("全国高校名单校验失败")
    sheet = xlrd.open_workbook(str(path)).sheet_by_index(0)
    result = {}
    for i in range(3, sheet.nrows):
        label, name, identifier, _, city, _, note = sheet.row_values(i)
        if not name:
            province = next(p for p in PROVINCE_MAP.values() if label.startswith(p))
        else:
            # 跨省办学时以所在地为准。主管部门所属省与实际所在地可能不同。
            location = {"天津市": "天津", "北京市": "北京", "咸阳市": "陕西"}.get(city, province)
            nature = {"": "公办", "民办": "民办"}.get(note)
            if note.startswith("境外高等教育机构"):
                nature = "境外高校独立办学"
            result[name] = (location, nature, 0, 0)
            if name == "国际关系学院" and (int(identifier) != 4111010042 or city != "北京市"):
                raise ValueError("国际关系学院同名校区分依据有变，须人工核实")
    if len(result) != 2952:
        raise ValueError("全国普通高校数有变，须重新核实")
    result["深圳职业技术大学(深汕校区)"] = result["深圳职业技术大学"]
    return path, result

# 公告号、附件号、批次、首选科目、专项类型、原件组数。征集批次须分开处理。
SOURCES = [
    (4938408, 621515, "专科批", "历史类", "", 1165),
    (4938408, 621516, "专科批", "物理类", "", 1444),
    (4924250, 619638, "本科提前批", "历史类", "教师专项", 49),
    (4924250, 619639, "本科提前批", "物理类", "教师专项", 78),
    (4924250, 619640, "本科提前批", "历史类", "农村卫生专项", 18),
    (4924250, 619641, "本科提前批", "物理类", "农村卫生专项", 141),
    (4923886, 619579, "本科提前批", "历史类", "非军检、面试院校", 60),
    (4923886, 619580, "本科提前批", "物理类", "非军检、面试院校", 66),
    (4923339, 619468, "本科提前批", "历史类", "军检、面试院校", 49),
    (4923339, 619469, "本科提前批", "物理类", "军检、面试院校", 145),
    (4923339, 619470, "本科提前批", "物理类", "招飞", 2),
    (4937251, 621265, "专科提前批", "历史类", "农村卫生专项", 15),
    (4937251, 621266, "专科提前批", "物理类", "农村卫生专项", 66),
    (4936439, 1650788, "专科提前批", "历史类", "定向培养军士", 23),
    (4936439, 1650787, "专科提前批", "物理类", "定向培养军士", 34),
]
IMAGE_HASH = {
    1650788: "a8279b5cc06d13b3c69ad3d3daeae98f30fcc59171c330b348fa31520bcb0f51",
    1650787: "10b6f00f8fa4d4484c475ac4ec8d1f11825154a1a4b9d668d7584bc3a5416abf",
}


def read_attachment(post, attachment, category, batch):
    image = attachment in IMAGE_HASH
    prefix = "img/1" if image else "attachment/0"
    ext = "png" if image else "pdf"
    url = f"https://eea.gd.gov.cn/{prefix}/{attachment // 1000}/{attachment}/{post}.{ext}"
    path = Path(TMP_DIR) / f"{attachment}.{ext}"
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        with urlopen(url, timeout=35) as response:
            data = response.read()
        if not data.startswith(b"\x89PNG" if image else b"%PDF"):
            raise ValueError(f"附件格式错误 {url}")
        path.write_bytes(data)
    if image:
        if hashlib.sha256(path.read_bytes()).hexdigest() != IMAGE_HASH[attachment]:
            raise ValueError("原始图片已更新，请逐行核验转录文件")
        with Path(__file__).with_name("gd2026_early_groups.csv").open(encoding="utf-8-sig") as f:
            rows = [r[1:] for r in csv.reader(f) if r[0] == str(attachment)]
    else:
        import pdfplumber
        rows = []
        with pdfplumber.open(path) as doc:
            for i, page in enumerate(doc.pages):
                # 大字号水印跨多行。保留表格边框，按单元格读取，避免跨列换行。
                clean = page.filter(lambda o: o["object_type"] != "char" or o["size"] < 16)
                if not i:
                    title = re.sub(r"\s+", "", clean.extract_text())
                    if not all(word in title for word in ("广东省2026年", category[:2], batch[:2], "投档")):
                        raise ValueError(f"原件标题与预期不符 {path}")
                for table in clean.extract_tables():
                    for r in table:
                        if "院校代码" in str(r) or "投档情况" in str(r):
                            continue
                        rows.append([re.sub(r"\s+", "", cell or "") for cell in r])
    for r in rows:
        if (len(r) != 7 or not re.fullmatch(r"\d{5}", r[0]) or not r[1]
                or not re.fullmatch(r"\d{3}", r[2]) or not all(re.fullmatch(r"\d+|-", v) for v in r[3:])):
            raise ValueError(f"{path} 字段异常 {r}")
    return url, path, rows


def prepare():
    sources, keys = [], set()
    for post, attachment, batch, category, kind, expected in SOURCES:
        url, path, rows = read_attachment(post, attachment, category, batch)
        if len(rows) != expected:
            raise ValueError(f"{path} 原件组数异常 {len(rows)}/{expected}")
        for code, _, group, *_ in rows:
            key = batch, category, code, group
            if key in keys:
                raise ValueError(f"院校分组重复 {key}")
            keys.add(key)
        sources.append((url, path, batch, category, kind, rows))
    return sources


def build(sources, schools):
    by_batch = defaultdict(list)
    for _, _, batch, category, kind, raw in sources:
        for row in build_school_rows(raw, category, schools, batch=batch):
            if kind:
                typ = kind if row[5] == "普通类" else kind + "·" + row[5]
                row = row[:5] + (typ,) + row[6:]
            by_batch[batch].append(row)
    return by_batch


def complete_directory(cur, schools):
    """只补空值。国际关系学院同名且跨省，单独限定到广东 2026 本科提前批的 10042。"""
    cur.execute("""SELECT id,school_name FROM school_admission_score
                   WHERE province='广东' AND exam_year=2026 AND school_nature IS NULL
                   AND filed_count IS NOT NULL""")
    updates = [(schools[n][1], rid) for rid, n in cur.fetchall() if n in schools and schools[n][1]]
    if updates:
        cur.executemany("UPDATE school_admission_score SET school_nature=%s WHERE id=%s", updates)
    cur.execute("""UPDATE school_admission_score SET school_province='北京'
                   WHERE province='广东' AND exam_year=2026 AND batch='本科提前批'
                   AND school_code='10042' AND school_name='国际关系学院'
                   AND school_province='江苏' AND filed_count IS NOT NULL""")
    return len(updates), cur.rowcount


def save(cur, sources):
    path, directory_schools = directory()
    lock_dataset(cur)
    schools = {**directory_schools, **load_university_map(cur)}
    for batch, rows in build(sources, schools).items():
        if any(r[12]=="未知" for r in rows):
            raise ValueError("仍有院校归属未核验")
        merge_supplement(cur, "school_admission_score", SCHOOL_COLUMNS, rows,
                         {"province": "广东", "exam_year": 2026, "batch": batch},
                         "category school_code major_group",
                         "enroll_type plan_count filed_count min_score min_rank batch_line_diff")
        cur.execute("""SELECT id,category,school_code,major_group FROM school_admission_score
                       WHERE province='广东' AND exam_year=2026 AND batch=%s AND school_province='未知'""", (batch,))
        locations = {(r[3],r[2],r[6]):r[12] for r in rows}
        updates = [(locations[item[1:]],item[0]) for item in cur.fetchall() if item[1:] in locations]
        if updates:
            cur.executemany("UPDATE school_admission_score SET school_province=%s WHERE id=%s", updates)
    complete_directory(cur, directory_schools)
    mark_coverage(cur, "广东", 2026, ["物理类", "历史类"], "school_score", "PARTIAL",
                  "普通类已收录部分批次首次投档，未覆盖征集志愿")
    publish_version(cur)
    record_import(cur, "university", DIRECTORY_URL, path, 2952, "2026 教育部普通高校名单，用于核对院校所在地及办学性质")
    for url, path, batch, category, kind, rows in sources:
        record_import(cur, "school_score", url, path, len(rows), f"广东 2026 {batch} {category} {kind} 首次投档")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    sources = prepare()
    for batch, rows in build(sources, {}).items():
        print(batch, len(rows), "组，有效投档", sum(bool(row[-1]) for row in rows))
    if args.apply:
        with refresh_transaction() as cur:
            save(cur, sources)
        print("分批投档已写入")
    else:
        print("预览完成，未写入数据库")
