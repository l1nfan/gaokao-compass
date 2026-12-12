"""补录、推算、组覆盖和跨省修复的防误写测试。仅用内存数据。"""
import sqlite3
import unittest
from unittest.mock import MagicMock

from audit_admissions import gd_groups, interval
from collect_gd_universities import plan
from import_gd2026 import build_school_rows, parse_filing_line
from import_gd_batches import complete_directory
from import_gd_colleges import PLAN, additions, verify_groups
from import_xz_controls import controls
from repair_province_codes import detect
from test_data_repairs import Cursor


class QualityTests(unittest.TestCase):
    def test_estimate_only_for_unambiguous_single_scores(self):
        self.assertEqual(interval("600", 600, 910, 30891), (29982, 30891))
        for label, score, n, end in (("670以上", 670, 3, 3), ("670-750", 670, 3, 3),
                                      ("599", 600, 3, 3), ("600", 600, 0, 3),
                                      ("600", 600, None, 3), ("600", 600, 3, 2)):
            self.assertIsNone(interval(label, score, n, end))

    def test_group_totals_and_repeated_input(self):
        cur = MagicMock()
        cur.__iter__.return_value = [(2026, "历史类", "本科批", "10590", "（201）", "深圳大学", 10, 590)]
        row = plan("深圳大学", "历史", "201", "英语", 7, "不限")
        verify_groups(cur, [row], [])
        with self.assertRaisesRegex(ValueError, "超过"):
            verify_groups(cur, [row, dict(row, major_name="法学")], [])
        with self.assertRaisesRegex(ValueError, "重复项目"):
            additions(cur, PLAN, [row, row])
        with self.assertRaisesRegex(ValueError, "未核实"):
            verify_groups(cur, [dict(row, major_note="拟招生计划")], [])

    def test_group_coverage_excludes_filing_only_and_keeps_zero(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        cur = db.cursor(Cursor)
        cur.executescript("""
            CREATE TABLE enrollment_plan(province,exam_year,category,batch,school_code,major_group,plan_count);
            INSERT INTO enrollment_plan VALUES('广东',2026,'历史类','本科批','1','（201）',7);
            CREATE TABLE major_admission_score(province,exam_year,category,batch,school_code,major_group,min_score,major_note);
            INSERT INTO major_admission_score VALUES('广东',2026,'历史类','本科批','1','（201）',600,'专业投档口径');
            CREATE TABLE school_admission_score(province,exam_year,category,batch,school_code,major_group,
                school_name,enroll_type,plan_count,filed_count,enroll_count,school_nature,school_province,id);
            INSERT INTO school_admission_score VALUES
              ('广东',2026,'历史类','本科批','1','（201）','甲','普通类',8,8,NULL,NULL,'广东',1),
              ('广东',2026,'历史类','本科提前批','10042','（201）','国际关系学院','普通类',1,0,NULL,'公办','江苏',2),
              ('广东',2025,'历史类','本科提前批','10042','（201）','国际关系学院','普通类',1,1,NULL,'公办','江苏',3);
        """)
        groups = gd_groups(cur, 2026)
        self.assertEqual(len(groups), 2)
        self.assertEqual({r[2]: r[-3:] for r in groups}, {"1": (1, 7, 0), "10042": (0, None, 0)})
        self.assertEqual(complete_directory(cur, {"甲": ("广东", "公办", 0, 0)}), (1, 1))
        self.assertEqual(complete_directory(cur, {}), (0, 0))
        self.assertEqual(cur.execute("SELECT school_province FROM school_admission_score ORDER BY id").fetchall(),
                         [("广东",), ("北京",), ("江苏",)])

    def test_campus_retains_dedicated_code(self):
        raw = parse_filing_line("80003 广东工业大学(揭阳校区) 252 670 670 587 43532")
        row, = build_school_rows([raw], "物理类", {})
        self.assertEqual(row[1:3], ("广东工业大学", "80003"))

    def test_unknown_archive_has_no_automatic_province_repair(self):
        cur = MagicMock()
        cur.fetchall.return_value = [("陕西", 2023, 1)]
        with self.assertRaisesRegex(ValueError, "归档"):
            detect(cur)
        cur.execute.assert_called_once()

    def test_tibet_keeps_applicant_types_separate(self):
        years = controls()
        self.assertEqual(sum(map(len, years.values())), 60)
        self.assertEqual({r[4] for r in years[2022]}, {"少数民族", "汉族"})
        self.assertEqual({r[4] for r in years[2026]}, {"A类考生", "B类考生"})


if __name__ == "__main__":
    unittest.main()
