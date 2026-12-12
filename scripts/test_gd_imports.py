"""广东增补导入回归。模拟旧数据和新数据，不使用真实数据库或联网下载。"""
import sqlite3
import unittest
from pathlib import Path
from unittest.mock import patch

import import_2026_major_szu as sz
import import_gd2026 as gd
from test_data_repairs import Cursor


class GuangdongImportTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.cur = self.db.cursor(Cursor)
        self.cur.executescript("""
            CREATE TABLE score_ranking(id INTEGER PRIMARY KEY,exam_year,category,batch,control_line,
                score,score_value,segment_count,cumulative_count,rank_range,historical_score,province);
            CREATE TABLE school_admission_score(id INTEGER PRIMARY KEY,exam_year,school_name,school_code,
                category,batch,enroll_type,major_group,subject_requirement,enroll_count,min_score,min_rank,
                batch_line_diff,school_province,school_nature,is_985,is_211,province,plan_count,filed_count);
            CREATE TABLE major_admission_score(id INTEGER PRIMARY KEY,exam_year,school_name,school_code,
                category,batch,major_name,major_code,major_group,major_note,subject_requirement,enroll_count,
                min_score,min_rank,school_province,school_nature,is_985,is_211,province);
            CREATE TABLE score_filter_options(province,exam_year,dim,value,cnt);
        """)
        for module in (gd, sz):
            for func in ("lock_dataset", "mark_coverage", "publish_version"):
                mock = patch.object(module, func)
                mock.start()
                self.addCleanup(mock.stop)

    def test_group_plans_zero_filings_and_enrollment_stay_separate(self):
        self.cur.execute("""INSERT INTO school_admission_score
            (exam_year,school_name,school_code,category,batch,enroll_type,major_group,
             subject_requirement,enroll_count,min_score,min_rank,province)
            VALUES (2026,'已有校名','10001','物理类','本科批','普通类','（205）','物理',42,690,110,'广东')""")
        scores = gd.build_score_rows([(699, (2, 2, 2, 2))], "物理类")
        rows = gd.build_school_rows([
            gd.parse_filing_line("10001 甲大学 (中外合作办学) 205 40 42 690 110"),
            gd.parse_filing_line("10533 中南大学(高校专项计划) 216 2 0 - -")], "物理类", {})
        gd.save_rows(self.cur, scores, rows)
        self.assertEqual(self.cur.execute("""SELECT school_name,enroll_type,subject_requirement,plan_count,
            filed_count,enroll_count,min_score,min_rank FROM school_admission_score ORDER BY id""").fetchall(), [
            ("已有校名", "中外合作办学", "物理", 40, 42, None, 690, 110),
            ("中南大学", "高校专项计划", None, 2, 0, None, None, None)])
        self.cur.execute("UPDATE school_admission_score SET enroll_count=42 WHERE id=1")
        before = self.db.total_changes
        gd.save_rows(self.cur, scores, rows)
        self.assertEqual(self.db.total_changes, before)
        with self.assertRaisesRegex(ValueError, "投档数"):
            gd.build_school_rows([gd.parse_filing_line("10001 甲大学 205 40 42 - -")], "物理类", {})

    @patch.object(sz, "EXPECTED", {"历史类": 2})
    @patch.object(sz, "EXPECTED_GROUPS", {"历史类": (1, 266)})
    def test_group_migration_updates_in_place_and_preserves_independent_counts(self):
        rows = [("历史类", 205, "人文学院", "汉语言文学", 266, 591, 4887, None),
                ("历史类", 205, "人文学院", "中国语言文学类", None, 583, 6896, None)]
        with self.assertRaisesRegex(ValueError, "投档组不完整"):
            sz.save_records(self.cur, rows)
        self.cur.executescript("""
            INSERT INTO school_admission_score
                (exam_year,school_code,category,batch,major_group,filed_count,province)
                VALUES (2026,'10590','历史类','本科批','（205）',267,'广东');
            INSERT INTO major_admission_score(id,exam_year,school_name,category,batch,major_name,
                 major_code,major_group,enroll_count,min_score,min_rank,province)
                VALUES (16,2026,'深圳大学','历史类','本科批','汉语言文学','017','（207）',266,591,4887,'广东'),
                       (38,2026,'深圳大学','历史类','本科批','中国语言文学类','018','（207）',55,583,6896,'广东');
        """)
        sz.save_records(self.cur, rows)
        self.assertEqual(self.cur.execute("""SELECT id,major_code,major_group,enroll_count
            FROM major_admission_score ORDER BY id""").fetchall(),
            [(16,"017","（205）",None),(38,"018","（205）",55)])
        self.assertEqual(self.cur.execute("SELECT filed_count,enroll_count FROM school_admission_score").fetchone(),
                         (267, 266))
        before = self.db.total_changes
        sz.save_records(self.cur, rows)
        self.assertEqual(self.db.total_changes, before)

    @unittest.skipUnless(Path(sz.DEFAULT_PDF).is_file(), "无本地深圳大学附件")
    def test_szu_original(self):
        rows = sz.parse_pdf(sz.DEFAULT_PDF)
        self.assertEqual(len(sz.validate_records(rows)), 39)
        self.assertEqual({g: sum(r[1] == g for r in rows) for g in sz.LEGACY_GROUPS},
                         {205: 4, 242: 2, 237: 5, 236: 6})

    @unittest.skipUnless(all((Path(gd.TMP_DIR) / (n + ".pdf")).is_file() for n in gd.OFFICIAL),
                         "无本地广东分段、投档附件")
    def test_guangdong_original(self):
        scores, admissions = [], {}
        for category, prefix, top in (("物理类", "physics", 699), ("历史类", "history", 669)):
            scores.extend(gd.build_score_rows(gd.parse_segments(prefix + "_segments", top), category))
            admissions[category] = gd.parse_toudang(prefix + "_toudang")
        self.assertEqual(len(gd.build_and_check(admissions, scores, {})), 6047)
        admissions["历史类"].pop()
        with self.assertRaisesRegex(ValueError, "投档行数"):
            gd.build_and_check(admissions, scores, {})


if __name__ == "__main__":
    unittest.main()
