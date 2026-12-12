"""只导入按公告核对的西藏普通文理科控制线。保留原年度批次口径及考生类别。

不含艺体类、部队生源或西藏班（校）。CSV 是结构化人工摘录，日志摘要对应整份 CSV。
"""
import argparse
import csv
from pathlib import Path

from control_line_data import publish


SOURCE = Path(__file__).with_name("xz_controls.csv")


def controls(path=SOURCE):
    by_year = {year: [] for year in range(2022, 2027)}
    with path.open(encoding="utf-8-sig", newline="") as source:
        for row in csv.DictReader(source):
            year = int(row["year"])
            batches = (("重点本科", "普通本科", "高职（专科）") if year == 2022
                       else ("本科一批", "本科二批", "专科批"))
            for category, kind in (("文科", "arts"), ("理科", "science")):
                scores = [int(row[kind + "_" + col]) for col in ("first", "second", "college")]
                if not 750 >= scores[0] > scores[1] > scores[2] > 0:
                    raise ValueError(f"{year} {category} 控制线异常")
                for batch, score in zip(batches, scores, strict=True):
                    by_year[year].append(("西藏", year, category, batch, row["type"], score, row["source"]))
    for year, rows in by_year.items():
        types = {"少数民族", "汉族"} if year == 2022 else {"A类考生", "B类考生"}
        if (len(rows) != 12 or {r[4] for r in rows} != types or len({r[-1] for r in rows}) != 1
                or not all(r[-1].startswith("https://") for r in rows)):
            raise ValueError(f"{year} 年控制线类别或来源不完整")
    return by_year


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="实际入库，默认仅预览")
    args = parser.parse_args()
    by_year = controls()
    for year, rows in by_year.items():
        print(year, "西藏", len(rows), "条", rows[0][-1])
    if args.apply:
        publish("西藏", by_year, {y: SOURCE for y in by_year}, "文理控制线，摘要对应 xz_controls.csv 摘录")


if __name__ == "__main__":
    main()
