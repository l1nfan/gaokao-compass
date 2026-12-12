"""采集广东高校公开的分专业计划和录取表，输出 CSV 供审核。不会写数据库。

依赖 lxml、pdfplumber。本地已有原始附件时可用 --offline 重新生成。
2025 数据仅取广东普通物理、历史，2026 还包括地方专项及有明确计划的部分提前批。
图片表的人工核对值与文件散列绑定，原件更新时须重新核对。
"""
import argparse
import csv
import hashlib
import re
from collections import Counter
from pathlib import Path
from urllib.request import urlopen, Request
from lxml import html
import pdfplumber

BASE = Path(__file__).resolve().parents[1] / ".work" / "tmp" / "college_sources"
TRANSCRIPTS = Path(__file__).with_name("gd_transcriptions")
SOURCES = {
    "szu_plan.pdf": "https://zs.szu.edu.cn/images/22/gdjh.pdf",
    "gduf_a.png": "https://zs.gduf.edu.cn/__local/4/6E/FA/8F3BAEA0C53841AE5D25F588638_99FA0648_4318D.png",
    "gduf_b.png": "https://zs.gduf.edu.cn/__local/F/5B/D9/F462F4723999FEF983E167F0F10_D68FD291_290B4.png",
    "scau.html": "https://zsb.scau.edu.cn/2026/list.htm",
    "dgut_score.html": "https://zsb.dgut.edu.cn/bkszs/lnlq/1js43i3j6i9s0.shtml",
    "dgut_plan.html": "https://zsb.dgut.edu.cn/bkszs/zsjh/1js43r3k02le1.shtml",
    "gdou2025.html": "https://zsjy.gdou.edu.cn/info/1174/1606.htm",
    "gdufe_p.pdf": "https://zsb.gdufe.edu.cn/_upload/article/files/94/b2/ed28551a41dd9a23c1f56ab68757/f536d1a9-7075-46ca-badc-a68f691d98d5.pdf",
    "gdufe_h.pdf": "https://zsb.gdufe.edu.cn/_upload/article/files/a8/29/cd9087f8484194a3c983a92a7c6c/93a40a29-3e2e-451a-937c-77933b0d0320.pdf",
    "gdufe26h.pdf": "https://zsb.gdufe.edu.cn/_upload/article/files/ff/e0/ffb10bff411ca2ab8cb19d9eec9e/b4b01047-eca2-412b-882a-455354f9e402.pdf",
    "gdufe26p.pdf": "https://zsb.gdufe.edu.cn/_upload/article/files/1c/d1/a2a68b814ebd99399b56d0df9b67/66582a53-5b2f-4552-9678-a8e76d35cd83.pdf",
    "gdmu25.png": "https://zs.gdmu.edu.cn/__local/2/41/7A/113DFFC3939BC08991556ED7462_225BCC82_C482.png",
    "gdmu26.png": "https://zs.gdmu.edu.cn/__local/D/1E/B3/C23A5A3F9FB0C6ED5507BAD450E_56AB47AA_723A.png",
    "lnc.html": "https://lnc.edu.cn/zsw/zsjh/zmqu2enjjr",
}
IMAGES = {
    "szu_plan.pdf": "6edea1c9b57a104df8ca2f0f4a748d99bd52ff534b43320bb48778e09b852634",
    "gduf_a.png": "96c48b3fa3cf38ef89c2e79faa6e8aa6b5260f1d924f077cc4b732de23673204",
    "gduf_b.png": "9e1c759e226b1ba0c1e30a245ffd8dc03e3574eb3882f02ac3327e34141586a0",
    "gdmu25.png": "5ee9f0d9eb69c3ab617561b8e6cca2f23622c1127e21d8daad09da8725f53b4a",
    "gdmu26.png": "45f2019af3899fc73b444b123a2d607c13e52638444deb6facfb169fcb116f2c",
}
SCHOOLS = {
    "广东财经大学": 10592, "广东海洋大学": 10566, "东莞理工学院": 11819,
    "华南农业大学": 10564, "广东医科大学": 10571, "深圳大学": 10590,
    "广东岭南职业技术学院": 12749, "广东金融学院": 11540, "广东工业大学": 11845,
    "广州新华学院": 13902,
}
GDUT_FILES = {
    "gdut26p.jpg": ("https://zsb.gdut.edu.cn/__local/D/C7/AF/1D9ED544E04C06F1CB5F97F1826_C3B99355_19537A.jpg",
                    "29c47531195bd7a4f9670fed15c6a2a43d3263295ad1f47166f5d8a2e08d8041"),
    "gdut26s.jpg": ("https://zsb.gdut.edu.cn/__local/C/56/24/7114069E12CCA1DFE7DE0871C9B_7F98408F_175590.png",
                    "47f22283df808e1d9083a4cb9722699028ce9fd0c168d374bbf356b3906e400b"),
    "gdut.txt": ("", "43dbb327dab95ea83294d1e2c47114fbbc2c0c5bff8c93951ca253b7de4c888c"),
}
XINHUA_FILES = {
    "xhplan26.png": ("https://zsb.xhsysu.edu.cn/__local/3/80/24/D809496E07452712876120D1DDB_91B89CC1_5E5A7.png",
                     "f2aa135cae5e9677885aeba7f7384e5ebe416427a46d1b409ae22f48fb3b010b"),
    "xh26.png": ("https://zsb.xhsysu.edu.cn/__local/A/D8/E1/CC85326F4734A074818A8DA5136_5C0C4245_4326D.png",
                 "4606977dacf860bd8df139afd11eba97d1a8fc55f398267e95bfb280d49bcd74"),
    "xh.txt": ("", "b9a77659b50ff1736c4253e69ec2f356c8a4ad9e99c414d78ec3165efee4743d"),
}
CORE = "exam_year school_name school_code category batch major_name major_code major_group major_note subject_requirement"
FIELDS = {
    "enrollment_plan": CORE + " enroll_type plan_count duration_years tuition",
    "major_admission_score": CORE + " enroll_count min_score min_rank school_province school_nature is_985 is_211",
}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def materialize(folder, name, offline):
    path = folder / name
    if not path.exists() and not offline:
        with urlopen(Request(SOURCES[name], headers={"User-Agent": "Mozilla/5.0"}), timeout=60) as resp:
            data = resp.read()
        require(len(data) > 5000 and (not name.endswith(".pdf") or data.startswith(b"%PDF")), name)
        if name in IMAGES:
            require(hashlib.sha256(data).hexdigest() == IMAGES[name], f"原件已更改，须重核 {name}")
        path.write_bytes(data)
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    if name in IMAGES:
        require(digest == IMAGES[name], f"原件已更改，须重核 {name}")
    return path, digest


def text(cell):
    return "".join(cell.text_content().split())


def table_rows(table):
    """还原 rowspan/colspan，缺列时禁止悄悄移动到错误科类。"""
    spans = {}
    for y, tr in enumerate(table.xpath('.//tr')):
        x = 0
        for td in tr.xpath('td|th'):
            while (y, x) in spans:
                x += 1
            value = text(td)
            for dy in range(int(td.get("rowspan", 1))):
                for dx in range(int(td.get("colspan", 1))):
                    require((y+dy, x+dx) not in spans, "表格单元格重叠")
                    spans[y+dy, x+dx] = value
            x += int(td.get("colspan", 1))
        yield [spans[y, j] for j in range(1 + max(k for i, k in spans if i == y))]


def core(school, category, group, major, code="", note="", batch="本科批"):
    major = major.replace("(", "（").replace(")", "）")
    base, sep, suffix = major.partition("（")
    require(base and (not sep or suffix.endswith("）")), f"专业名异常 {major}")
    remarks = "；".join(x for x in (sep+suffix, note) if x)
    require(category in ("物理", "历史") and re.fullmatch(r"\d{3}", str(group)), f"{school}/{category}/{group}")
    return dict(province="广东", school_name=school, school_code=str(SCHOOLS[school]),
                category=category+"类", batch=batch, major_name=base, major_code=code,
                major_group=f"（{group}）", major_note=remarks)


def score(school, cat, group, name, count, low, rank, **kw):
    row = core(school, cat, group, name, **kw)
    require(0 < int(low) <= 750 and int(rank) > 0 and (not count or int(count) > 0), str(row))
    return dict(row, exam_year=2025, min_score=int(low), min_rank=int(rank),
                enroll_count=int(count) if count else "", school_province="广东",
                school_nature="公办", is_985=0, is_211=0)


def plan(school, cat, group, name, count, secondary, kind="普通类", years="", fee="", **kw):
    row = core(school, cat, group, name, **kw)
    require(int(count) > 0 and secondary in ("", "化学", "不限", "政治", "生物", "地理"), str(row))
    if kind == "普通类":
        for flag in ("地方专项", "中外合作办学", "中外联合培养", "国际班"):
            if flag in name:
                kind = flag
                break
    return dict(row, exam_year=2026, enroll_type=kind, plan_count=int(count),
                subject_requirement=f"首选{cat}，再选{secondary}" if secondary else "",
                tuition=fee, duration_years=years)


def parse_gdufe(path, category, year):
    school = "广东财经大学"
    with pdfplumber.open(path) as pdf:
        for page in pdf.pages:
            clean = page.filter(lambda obj: obj.get("size", 0) < 22)
            title = clean.extract_text().splitlines()[0]
            require(str(year) in title and category+"类" in title, title)
            group = None
            for table in clean.extract_tables():
                for cells in table:
                    row = ["".join((s or "").split()) for s in cells]
                    if row[0].startswith("专业"):
                        group = None
                    elif year == 2025:
                        code, name, label, n, high, low, _, best, rank = row
                        require(int(best) <= int(rank) and int(high) >= int(low), str(row))
                        yield score(school, category, label[:3], name, n, low, rank,
                                    code=code, note="地方专项" if "地方专项" in label else "")
                    else:
                        first, _, code, name, n, secondary, campus = row
                        group = first or group
                        require(group and re.fullmatch(r"\d{3}", code), str(row))
                        campus = {"1+3": "佛山1年、广州3年", "2+2": "佛山2年、广州2年",
                                  "3+1": "佛山3年、广州1年"}.get(campus, campus)
                        yield plan(school, category, group, name, n, secondary, code=code,
                                   note="就读校区 " + campus)


def parse_gdou(doc):
    for t in doc.xpath('//table'):
        rows = iter(table_rows(t))
        require(next(rows)[6:8] == ["投档最低分", "投档最低排位"], "广海表头变化")
        for row in rows:
            batch, kind, cat, name, _, n, low, rank, _, group, _, campus = row
            if cat not in ("物理", "历史"):
                continue
            # 该组计划按广海的生物科学招生，与广医科联合培养。
            if name.startswith("海洋药学+生物科学"):
                name = "生物科学（" + name + "）"
            yield score("广东海洋大学", cat, group, name, n, low, rank,
                        batch={"提前批本科": "本科提前批", "本科": "本科批"}[batch],
                        note="；".join(x for x in (campus, "专业投档口径", kind if kind!="普通类" else "") if x))


def parse_dgut_scores(doc):
    group = None
    for tr in doc.xpath('//tr'):
        row = [text(td) for td in tr.xpath('td|th')]
        if row[0].startswith("2025"):
            group = re.search(r"(\d{3})(物理|历史)专业组", row[0])
            header = row[0]
        elif group and row[0] not in ("", "合计", "录取专业"):
            name, n, low, rank, high, best = row[:6]
            require(int(high) >= int(low) and int(best) <= int(rank), str(row))
            yield score("东莞理工学院", group[2], group[1], name, n, low, rank,
                        note=header.partition("（")[2].rstrip("）"))


def parse_scau(doc):
    for row in table_rows(doc.xpath("//table")[0]):
        if not re.fullmatch(r"\d{3}-.+", row[0]) or row[0].startswith("28"):
            continue
        group = row[0][:3]
        cat, secondary = row[1].split(",")
        kind = {"191": "种业振兴", "271": "地方专项", "251": "国际班", "252": "国际班",
                "253": "中外合作办学", "209": "国际班"}.get(group, "普通类")
        yield plan("华南农业大学", cat, group, row[2], row[3], secondary, kind=kind,
                   note=row[0][4:], batch="本科提前批" if group == "191" else "本科批")


def parse_dgut_plans(doc):
    tables = doc.xpath("//table")
    groups = {r[0]: r for r in list(table_rows(tables[2]))[2:]}
    rows = list(table_rows(tables[0]))
    require(rows[2][3:10] == ["全省（物理）", "全省（历史）", "非东莞市(历史)", "非东莞市(物理)",
                              "东莞市(历史)", "东莞市(物理)", "地方专项计划（全省物理）"], "莞工表头变化")
    for row in rows[3:-2]:
        college, name = row[:2]
        if row[14] in ("不提（艺术）", "不提（体育）"):
            continue
        if college == "粤台产业科技学院":
            province_group = "212"
        elif "中外合作办学" in name:
            province_group = "219"
        elif "杨振宁" in name:
            province_group = "216"
        elif "联合学士" in row[16]:
            province_group = "215"
        else:
            province_group = "201" if name == "计算机类" else "203"
        for i, group in enumerate([province_group, "214", "206", "202", "207", "204", "211"], 3):
            if not row[i]:
                continue
            _, cat, second, majors, region, kind = groups[group]
            require(re.split(r"[(（]", name)[0] in majors, f"{name} 不在分组 {group}")
            if group == "219":
                kind = "中外合作办学"
            if group == "216":
                kind = "普通类"
            notes = ["限招" + region + "考生" if region != "全省" else "", row[16], row[17]+"校区"]
            yield plan("东莞理工学院", cat, group, name, row[i],
                       "不限" if second.startswith("不提") else second,
                       kind=kind or "普通类", note="；".join(x for x in notes if x))


def parse_lnc(doc):
    rows = list(table_rows(doc.xpath("//table")[0]))
    require("拟招生" in text(doc.xpath("//title")[0]), "岭南计划版本变化")
    for row in rows[2:]:
        if row[0] == "总计":
            break
        _, name, gh, ch, nh, gp, cp, np, total, fee, campus, notes = row
        require(int(nh)+int(np) == int(total), str(row))
        for cat, group, code, n in (("历史", gh, ch, nh), ("物理", gp, cp, np)):
            yield plan("广东岭南职业技术学院", cat, group, name, n, "", code=code,
                       kind="三二分段" if "三二分段" in name else "普通类",
                       note="；".join(x for x in ("拟招生计划", campus, notes) if x),
                       fee=int(fee), batch="专科批")


def parse_scan(source, fields):
    if source.startswith("gduf_"):
        group, name, n, low, rank = fields
        cat = "物理" if source == "gduf_a.png" else "历史"
        note = "清远校区" if group == "227" else "中外联合培养" if group in {"216", "228", "229"} else ""
        return score("广东金融学院", cat, group, name, n, low, rank, note=note)
    if source == "gdmu25.png":
        group, name, low, rank = fields
        cat = "历史" if group == "212" else "物理"
        return score("广东医科大学", cat, group, name, None, low, rank)
    if source == "gdmu26.png":
        group, code, name, n, years, fee = fields
        index = int(code)
        cat = "历史" if group == "214" else "物理"
        secondary = "化学" if index <= 30 else "不限"
        note = "湛江校区" if index in (3, 4, 5, 6, 17) else "东莞校区"
        if index <= 24 or index in (26, 27, 28, 31, 59):
            note += "；不招色盲色弱"
        return plan("广东医科大学", cat, group, name, n, secondary, code=code, years=years+"年", fee=int(fee), note=note)
    require(source == "szu_plan.pdf", source)
    group, code, n, name = fields
    cat = "物理" if int(group) >= 221 else "历史"
    secondary = "化学"
    if cat == "历史" or int(group) in (222, 224, 227, 232, 233, 235, 240, 241, 245, 252, 254):
        secondary = "不限"
    if int(group) in (239, 255):
        secondary = "生物"
    notes = []
    index = int(code)
    if name.startswith(("建筑", "材料类")):
        notes.append("不招色盲")
    if name == "建筑类":
        notes.append("城乡规划（智能空间治理）专业学制为四年")
    if name.startswith("英语"):
        notes.append("仅招英语语种")
    if name.startswith("教育技术学"):
        notes.append("师范")
    if 207 <= index <= 210:
        notes.append("外语单科不低于125分，非英语语种慎重报考")
    if int(group) in (226, 228, 236, 239, 243, 244, 255, 256):
        notes.append("不招色盲色弱")
    if name == "口腔医学":
        notes.append("请惯用左手的考生慎重报考")
    years = "五年" if name.startswith(("建筑", "口腔医学", "临床医学", "预防医学")) else "四年"
    return plan("深圳大学", cat, group, name, n, secondary, code=code, note="；".join(notes),
                years=years, kind="地方专项" if index >= 300 else "普通类")


def transcript(folder, name):
    path = folder / name
    return path if path.is_file() else TRANSCRIPTS / name


def scan_rows(folder):
    path = transcript(folder, "manual.txt")
    require(hashlib.sha256(path.read_bytes()).hexdigest() ==
            "6c34d4f7768c60ac84bcf3150040b6bc3cec049263b577c016dbbe8c04b68609",
            "本地转录与核验版本不一致，需重新核对")
    source = ""
    for line in path.read_text("utf8").splitlines():
        if line.startswith("["):
            source = line.strip("[]")
        elif line and not line.startswith("#"):
            yield source, parse_scan(source, line.split())


EXPECTED = {
    "scau.html": 182, "dgut_score.html": 134, "dgut_plan.html": 117, "gdou2025.html": 118,
    "gdufe_p.pdf": 90, "gdufe_h.pdf": 62, "gdufe26h.pdf": 55, "gdufe26p.pdf": 81,
    "gdmu25.png": 49, "gdmu26.png": 43, "gduf_a.png": 56, "gduf_b.png": 37,
    "szu_plan.pdf": 145, "lnc.html": 112,
}


def collect(folder, offline=False, with_manual=False):
    parsers = {"scau.html": parse_scau, "dgut_plan.html": parse_dgut_plans,
               "dgut_score.html": parse_dgut_scores, "gdou2025.html": parse_gdou,
               "lnc.html": parse_lnc}
    manual = list(scan_rows(folder)) if with_manual else []
    for name, url in SOURCES.items():
        if name in IMAGES and not with_manual:
            continue
        path, digest = materialize(folder, name, offline)
        if name in parsers:
            doc = html.fromstring(path.read_text("utf-8-sig"))
            rows = list(parsers[name](doc))
        elif name in IMAGES:
            rows = [row for src, row in manual if src == name]
        else:
            rows = list(parse_gdufe(path, "历史" if name.endswith("h.pdf") else "物理",
                                    2026 if "26" in name else 2025))
        require(len(rows) == EXPECTED[name], f"{name} 解析行数异常 {len(rows)}")
        keys = {(r["category"], r["major_group"], r["major_name"], r["major_note"], r["major_code"]) for r in rows}
        require(len(keys) == len(rows), f"{name} 重复")
        for row in rows:
            yield dict(row, source_url=url, source_sha256=digest)


def check_scores(rows, cur):
    """年、省、文理、批次、院校、组号、专业一致才允许发布。位次必须落在对应分数段。"""
    cur.execute("""SELECT category,score_value,segment_count,cumulative_count
                   FROM score_ranking WHERE province='广东' AND exam_year=2025 AND batch='本科批'""")
    ranks = {(cat, val): (end-size+1, end) for cat, val, size, end in cur.fetchall()}
    cur.execute("""SELECT school_name,school_code,category,batch,major_group,major_name,
                          major_code,subject_requirement FROM enrollment_plan
                   WHERE province='广东' AND exam_year=2025
                     AND category IN ('物理类','历史类') AND batch IN ('本科批','本科提前批')""")
    index = {}
    for *key, code, subject in cur.fetchall():
        index.setdefault(tuple(key), []).append((code, subject))
    for r in rows:
        lo, hi = ranks[r["category"], r["min_score"]]
        require(lo <= r["min_rank"] <= hi, f"位次不符 {r}")
        key = tuple(r[k] for k in ("school_name", "school_code", "category", "batch", "major_group", "major_name"))
        variants = index.get(key, [])
        require(variants, f"同年计划无匹配 {key}")
        subjects = {subject for _, subject in variants}
        if len(subjects) == 1:
            r["subject_requirement"] = next(iter(subjects))
        # 旧档有多个方向复用同一专业代码的情形，只在唯一匹配时补代码。
        if not r["major_code"] and len(variants) == 1:
            r["major_code"] = variants[0][0]


def gdut_campus(code):
    if 111 <= code <= 118:
        return "揭阳校区"
    if 121 <= code <= 129:
        return "番禺校区"
    if 82 <= code <= 87 or code in (138, 146, 181, 182, 183):
        return "东风路校区"
    if (code <= 2 or 21 <= code <= 72 or 160 <= code <= 179
            or code in (130, 136, 139, 142, 144, 145, 151, 184)):
        return "大学城校区"
    return "龙洞校区"


def fetch_missing(folder, files):
    for filename, (url, digest) in files.items():
        path = folder / filename
        if not url or path.exists():
            continue
        with urlopen(Request(url, headers={"User-Agent": "Mozilla/5.0"}), timeout=60) as response:
            data = response.read()
        require(hashlib.sha256(data).hexdigest() == digest, f"附件变化，须重新核对 {filename}")
        with path.open("xb") as target:
            target.write(data)


def checked_ranks(folder, files, cur):
    for filename, (url, digest) in files.items():
        path = folder / filename if url else transcript(folder, filename)
        require(hashlib.sha256(path.read_bytes()).hexdigest() == digest,
                f"原件或转录表发生变化，须重新核对 {filename}")
    cur.execute("""SELECT category,score_value,segment_count,cumulative_count FROM score_ranking
                   WHERE province='广东' AND exam_year=2026 AND batch='本科批'""")
    return {(cat, val): (end-size+1, end) for cat, val, size, end in cur.fetchall()}


def collect_gdut(folder, cur):
    """复核广工在粤物理、历史两类分专业计划和录取。招生计划、投档人数、录取人数分别取各自原表。"""
    ranks = checked_ranks(folder, GDUT_FILES, cur)
    plans, scores, groups, codes = [], [], {}, set()
    for line in transcript(folder, "gdut.txt").read_text("utf8").splitlines():
        if not line or line.startswith("#"):
            continue
        group, code, name, seats, admitted, low, rank = line.split()
        g = int(group)
        require(code not in codes and re.fullmatch(r"\d{3}", code), f"广工专业代码异常 {line}")
        codes.add(code)
        cat = "历史" if g <= 205 or g in (251, 261, 263, 265, 267, 273, 281) else "物理"
        unrestricted = cat == "历史" or g in (214, 226, 227, 232, 233, 264, 266, 272, 279, 283)
        kind = "普通类"
        if 261 <= g <= 278:
            kind = "国际班"
        elif g == 279:
            kind = "中外合作办学"
        elif g in (281, 282, 283):
            kind = "地方专项"
        campus = gdut_campus(int(code))
        note = campus if kind == "普通类" or kind in name else campus + "；" + kind
        p = plan("广东工业大学", cat, group, name, seats, "不限" if unrestricted else "化学",
                 kind=kind, code=code, note=note)
        s = score("广东工业大学", cat, group, name, admitted, low, rank, code=code, note=note)
        s.update(exam_year=2026, subject_requirement=p["subject_requirement"])
        if campus == "揭阳校区":
            p["school_code"] = s["school_code"] = "80003"
        for row, filename in ((p, "gdut26p.jpg"), (s, "gdut26s.jpg")):
            row["source_url"], row["source_sha256"] = GDUT_FILES[filename]
        start, end = ranks[s["category"], s["min_score"]]
        require(start <= s["min_rank"] <= end, f"广工位次不符 {line}")
        key = s["school_code"], s["category"], s["major_group"]
        cutoff = (s["min_score"], -s["min_rank"])
        groups[key] = min(groups.get(key, cutoff), cutoff)
        plans.append(p)
        scores.append(s)
    require(len(codes) == 165 and len(groups) == 54, "广工普通类专业或专业组不完整")
    cur.execute("""SELECT school_code,category,major_group,min_score,min_rank FROM school_admission_score
                   WHERE province='广东' AND exam_year=2026 AND batch='本科批'
                     AND school_name='广东工业大学' AND school_code IN ('11845','80003')
                     AND category IN ('物理类','历史类')""")
    published = {(code, cat, g): (score_value, -rank) for code, cat, g, score_value, rank in cur.fetchall()}
    require(groups == published, "广工专业分数与院校组投档最低分或最低位次不符")
    return plans, scores


def collect_xinhua(folder, cur):
    """广州新华学院按科类和完整专业名匹配同年计划。原表未给专业代码和录取人数，留空。"""
    ranks = checked_ranks(folder, XINHUA_FILES, cur)
    cur.execute("""SELECT category,major_group,min_score,min_rank FROM school_admission_score
                   WHERE province='广东' AND exam_year=2026 AND batch='本科批'
                     AND school_name='广州新华学院' AND school_code='13902'
                     AND category IN ('物理类','历史类')""")
    published = {(cat, g): (low, rank) for cat, g, low, rank in cur.fetchall()}
    plans, candidates, names, totals = [], [], set(), Counter()
    for line in transcript(folder, "xh.txt").read_text("utf8").splitlines():
        if not line or line.startswith("#"):
            continue
        group, name, seats, low, rank = line.split()
        cat = "历史" if group in ("201", "202") else "物理"
        secondary = {"201": "不限", "202": "地理", "203": "不限",
                     "204": "化学", "205": "地理", "206": "化学"}[group]
        require((cat, name) not in names, f"广州新华学院同名专业不能唯一匹配 {line}")
        names.add((cat, name))
        totals[group] += int(seats)
        p = plan("广州新华学院", cat, group, name, seats, secondary)
        s = score("广州新华学院", cat, group, name, None, low, rank)
        s.update(exam_year=2026, subject_requirement=p["subject_requirement"], school_nature="民办")
        p["source_url"], p["source_sha256"] = XINHUA_FILES["xhplan26.png"]
        s["source_url"], s["source_sha256"] = XINHUA_FILES["xh26.png"]
        start, end = ranks[s["category"], s["min_score"]]
        require(start <= s["min_rank"] <= end, f"广州新华学院位次不符 {line}")
        plans.append(p)
        candidates.append(s)
    require(totals == {"201": 874, "202": 25, "203": 965, "204": 620, "205": 55, "206": 880},
            "广州新华学院计划数与专业组合计不一致")
    # 206 组中两专业公布同一最低位次，另有一项低于本组首次投档线。保留原表，暂不发布这三项成绩。
    used = Counter((s["category"], s["min_rank"]) for s in candidates)
    scores = []
    for s in candidates:
        low, rank = published[s["category"], s["major_group"]]
        if (used[s["category"], s["min_rank"]] == 1
                and s["min_score"] >= low and s["min_rank"] <= rank):
            scores.append(s)
    require(len(plans) == 80 and len(scores) == 77, "广州新华学院需要重新核对各组计划和录取")
    return plans, scores


def write_csv(path, kind, rows):
    columns = (FIELDS[kind] + " province source_url source_sha256").split()
    with path.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, columns)
        writer.writeheader()
        writer.writerows(rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", help="仅使用本地缓存")
    parser.add_argument("--folder", type=Path, default=BASE)
    parser.add_argument("--with-manual", action="store_true", help="同时核验本地 manual.txt 与扫描原件")
    parser.add_argument("--gdut", action="store_true", help="导出广东工业大学 2026 在粤分专业计划和录取")
    parser.add_argument("--xinhua", action="store_true", help="导出广州新华学院 2026 在粤分专业计划和录取")
    args = parser.parse_args()
    folder = args.folder
    folder.mkdir(parents=True, exist_ok=True)
    if not args.offline:
        if args.gdut:
            fetch_missing(folder, GDUT_FILES)
        if args.xinhua:
            fetch_missing(folder, XINHUA_FILES)
    rows = list(collect(folder, args.offline, args.with_manual))
    scores = [r for r in rows if "min_score" in r]
    plans = [r for r in rows if "plan_count" in r and r["batch"] != "专科批"]
    proposed = [r for r in rows if r["batch"] == "专科批"]
    from data_config import open_database
    with open_database() as db, db.cursor() as cur:
        cur.execute("START TRANSACTION READ ONLY")
        check_scores(scores, cur)
        if args.gdut:
            gdut_plans, gdut_scores = collect_gdut(folder, cur)
            write_csv(folder / "gdut_enrollment_plan.csv", "enrollment_plan", gdut_plans)
            write_csv(folder / "gdut_major_admission_score.csv", "major_admission_score", gdut_scores)
            print("广东工业大学 招生计划", len(gdut_plans), "专业录取", len(gdut_scores))
        if args.xinhua:
            xh_plans, xh_scores = collect_xinhua(folder, cur)
            write_csv(folder / "xinhua_enrollment_plan.csv", "enrollment_plan", xh_plans)
            write_csv(folder / "xinhua_major_admission_score.csv", "major_admission_score", xh_scores)
            print("广州新华学院 招生计划", len(xh_plans), "专业录取", len(xh_scores))
        db.rollback()
    # 拟计划和正式发布分开，避免下游把拟计划解释为当年在招。
    write_csv(folder / "proposed_plans.csv", "enrollment_plan", proposed)
    write_csv(folder / "enrollment_plan.csv", "enrollment_plan", plans)
    write_csv(folder / "major_admission_score.csv", "major_admission_score", scores)
    for label, items in (("招生计划", plans), ("专业录取", scores), ("仅供核对", proposed)):
        print(label, len(items), dict(Counter(r["school_name"] for r in items)))


if __name__ == "__main__":
    main()
