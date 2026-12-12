"""新疆文理科招生控制线。仅供按计划类型展示，绝不覆盖一分一段。

默认离线预览。--verify-sources 校验并缓存原表，--apply 再在事务内补缺。
原始公告是图片，按原图人工核对录入。校验值改变时须先核实新版原件。
"""
import argparse
import hashlib
from pathlib import Path
from typing import NamedTuple
from urllib.parse import quote
from urllib.request import urlopen

from control_line_data import publish


class Source(NamedTuple):
    page: str
    image: str
    sha256: str


CACHE = Path(__file__).resolve().parents[1] / ".work" / "tmp" / "xj-controls"
EDU = "https://jyt.xinjiang.gov.cn/edu/"
URL22 = EDU + "jydt/202206/85f9a1259f02468087a8d7e29b94f424"
URL23 = "https://www.hoxut.gov.cn/xjhsx/c110560/202306/435d045037614426819e2a76305982f7"
URL24 = EDU + "gsgg/202406/6cd9dcf29c1f470189d134d70a37f567"
SOURCES = {
    2022: Source(URL22 + ".shtml", URL22 + "/images/" + quote("分数线.jpg"),
                 "89b38f5ab039cdb2e0a1024cdbf2b4298e1361dab678bca6f7c70a5d39651343"),
    # 新疆教育厅 2023-06-25 公告链接 https://mp.weixin.qq.com/s/A1I6Dsc6enmgz5G9Pg_M9A
    # 和硕县人民政府转载的新疆招生原表，第一张图片为控制线。
    2023: Source(URL23 + ".shtml", URL23 + "/images/20230627121357689001.jpg",
                 "2a8e7bf24702294563440c0f8df8fed06e5e381eb8246263f815d2eb566d39f6"),
    2024: Source(URL24 + ".shtml", URL24 + "/images/" + quote("微信图片_20240625192507-20240625200634705.png"),
                 "a4f683c0e7f7b88e45ee84d0848df83947666351af6c73891c2d64d9b00b13b9"),
    2025: Source("https://www.xjzk.gov.cn/c/2025-06-25/494441.shtml",
                 "https://www.xjzk.gov.cn/upload/resources/image/2025/06/25/29511.jpg",
                 "0f628e8afad2b2e4c24d6fd2e731c1e971ccba3163e899cb72b8b1aec74731d8"),
    2026: Source("https://www.xjzk.gov.cn/c/2026-06-24/495382.shtml",
                 "https://www.xjzk.gov.cn/upload/resources/image/2026/06/24/30104.png",
                 "91cd756d423ca66226d7ec73099de532a79ef34caad13a967639e12144cc75c8"),
}

# 每项先文科、后理科，每科按本科一批、本科二批、高职（专科）参考线排列。
# 2023 选考民族语文的单列类只公布按成绩排序录取，无分数，不能沿用外语列。
LINES = {
    2022: {
        "普通类": ((443, 334, 140), (400, 290, 140)),
        "单列类（选考外语）": ((340, 275, 140), (308, 244, 140)),
        "单列类（选考民族语文）": ((353, 299, 140), (359, 299, 140)),
    },
    2023: {
        "普通类": ((458, 354, 140), (396, 285, 140)),
        "单列类（选考外语）": ((373, 309, 140), (324, 263, 140)),
    },
    2024: {
        "普通类": ((425, 304, 140), (390, 262, 140)),
        "单列类（选考外语）": ((351, 288, 140), (330, 259, 140)),
    },
    2025: {
        "普通类": ((451, 330, 140), (421, 280, 140)),
        "单列类": ((382, 319, 140), (350, 276, 140)),
    },
    2026: {
        "普通类": ((451, 315, 140), (468, 304, 140)),
        "单列类": ((394, 313, 140), (391, 302, 140)),
    },
}
BATCHES = ("本科一批", "本科二批", "专科批（参考分数线）")


def controls(year):
    rows = []
    for plan_type, pair in LINES[year].items():
        for category, values in zip(("文科", "理科"), pair, strict=True):
            if not 750 >= values[0] > values[1] > values[2] > 0:
                raise ValueError(f"{year} {plan_type} {category} 分数异常")
            for batch, score in zip(BATCHES, values, strict=True):
                rows.append(("新疆", year, category, batch, plan_type, score, SOURCES[year].page))
    return rows


def checked_source(year):
    src = SOURCES[year]
    path = CACHE / f"{year}{Path(src.image).suffix}"
    if path.exists():
        data = path.read_bytes()
    else:
        with urlopen(src.image, timeout=60) as response:
            data = response.read(2_000_000)
    if hashlib.sha256(data).hexdigest() != src.sha256:
        raise ValueError(f"{year} 原件校验失败，请人工核对 {src.page}")
    if not path.exists():
        path.parent.mkdir(exist_ok=True, parents=True)
        with path.open("xb") as target:
            target.write(data)
    return path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify-sources", action="store_true", help="核对并缓存原表，不写数据库")
    parser.add_argument("--apply", action="store_true", help="校验原件后补齐控制线")
    args = parser.parse_args()
    by_year = {year: controls(year) for year in LINES}
    for year, rows in by_year.items():
        print(f"{year} 年新疆文理科，{len(rows)} 条，{'、'.join(LINES[year])}")
    if not (args.verify_sources or args.apply):
        print("仅预览，未下载附件或连接数据库")
        return
    files = {year: checked_source(year) for year in by_year}
    print(f"{len(files)} 年原图校验通过")
    if args.apply:
        publish("新疆", by_year, files, "普通类及单列类文理控制线，专科为参考线")


if __name__ == "__main__":
    main()
