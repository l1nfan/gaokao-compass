"""校招网采集回归。只用内存表，扫描件齐全时额外重跑离线解析。"""
import sqlite3
import unittest
from unittest.mock import Mock

from lxml import html

import collect_gd_universities as colleges


class CollegeTests(unittest.TestCase):
    def test_merged_cells_keep_the_correct_group(self):
        doc = html.fromstring("""
            <table><tr><th colspan="2">计划</th><th>人数</th></tr>
            <tr><td rowspan="2">206</td><td>数字媒体技术</td><td>85</td></tr>
            <tr><td>软件工程</td><td>60</td></tr></table>""")
        self.assertEqual(list(colleges.table_rows(doc)), [
            ["计划", "计划", "人数"], ["206", "数字媒体技术", "85"], ["206", "软件工程", "60"]])

    def test_rank_and_plan_match_must_use_correct_batch_and_year(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        cur = db.cursor()
        cur.executescript("""
            CREATE TABLE score_ranking(province,exam_year,batch,category,score_value,segment_count,cumulative_count);
            INSERT INTO score_ranking VALUES ('广东',2025,'本科批','历史类',540,2,9),
                                             ('广东',2025,'专科批','历史类',540,3,19);
            CREATE TABLE enrollment_plan(province,exam_year,school_name,school_code,category,batch,
                                         major_group,major_name,major_code,subject_requirement);
            INSERT INTO enrollment_plan VALUES
              ('广东',2025,'广东金融学院','11540','历史类','本科批','（201）','法学','001','首选历史'),
              ('广东',2026,'广东金融学院','11540','历史类','本科批','（201）','法学','002','首选历史');
        """)
        row = colleges.score("广东金融学院", "历史", "201", "法学", None, 540, 8)
        colleges.check_scores([row], cur)
        self.assertEqual((row["major_code"], row["subject_requirement"], row["enroll_count"]),
                         ("001", "首选历史", ""))
        with self.assertRaisesRegex(ValueError, "位次"):
            colleges.check_scores([dict(row, min_rank=19)], cur)
        with self.assertRaisesRegex(ValueError, "同年计划"):
            colleges.check_scores([dict(row, major_group="（202）")], cur)

    def test_changed_scan_blocks_export_before_query(self):
        folder, cur = Mock(), Mock()
        folder.__truediv__ = Mock(return_value=Mock(read_bytes=Mock(return_value=b"edited")))
        with self.assertRaisesRegex(ValueError, "重新核对"):
            colleges.collect_gdut(folder, cur)
        cur.execute.assert_not_called()

    @unittest.skipUnless(all((colleges.BASE / n).is_file() for n in (*colleges.SOURCES, "manual.txt")),
                         "未提供广东校招网原件和核对表")
    def test_primary_sources(self):
        rows = list(colleges.collect(colleges.BASE, True, True))
        self.assertEqual(sum("min_score" in r for r in rows), 546)
        self.assertEqual(sum("plan_count" in r and r["batch"] != "专科批" for r in rows), 623)
        self.assertEqual(sum("拟招生计划" in r["major_note"] for r in rows), 112)
        self.assertTrue(all(len(r["source_sha256"]) == 64 and r["source_url"] for r in rows))


if __name__ == "__main__":
    unittest.main()
