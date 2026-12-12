"""数据修复回归。使用内存数据库和模拟连接，不访问本机 MySQL。"""
import os
from pathlib import Path
import sqlite3
import tempfile
import unittest
from unittest.mock import Mock, patch

import import_2026_major_szu as sz
import import_data
import import_gd2026 as gd
import init_database
import refresh_major_stats
from data_config import mysql_settings
from ranking_data import score_value
from repair_ranking_filters import repair


class InitializationTests(unittest.TestCase):
    @patch("data_config.open_database")
    def test_failed_refresh_rolls_back_the_delete(self, connect):
        conn = connect.return_value.__enter__.return_value
        cur = conn.cursor.return_value.__enter__.return_value
        cur.fetchone.return_value = (1,)

        def fail_on_insert(sql):
            if sql.strip().startswith("INSERT INTO major_stats"):
                raise RuntimeError("模拟聚合写入失败")

        cur.execute.side_effect = fail_on_insert
        with self.assertRaises(RuntimeError):
            refresh_major_stats.main()
        statements = [call.args[0].strip().upper() for call in cur.execute.call_args_list]
        self.assertIn("DELETE FROM MAJOR_STATS", statements)
        self.assertFalse(any(sql.startswith(("DROP ", "TRUNCATE ")) for sql in statements))
        conn.rollback.assert_called_once()
        conn.commit.assert_not_called()

    def test_environment_overrides_file_and_keeps_quoted_password(self):
        with tempfile.TemporaryDirectory() as directory, patch.dict(os.environ, {"MYSQL_PORT": "3307"}, clear=True):
            env = Path(directory) / ".env"
            env.write_text("MYSQL_DB=exam\nMYSQL_PORT=3308\nMYSQL_PASSWORD='x=y#z'\n", encoding="utf-8-sig")
            cfg = mysql_settings(env)
            self.assertEqual((cfg["database"], cfg["port"], cfg["password"]), ("exam", 3307, "x=y#z"))

    def test_bootstrap_only_creates_tables_and_inserts_config(self):
        statements = list(init_database.schema_statements())
        self.assertTrue(any(sql.startswith("CREATE TABLE score_ranking ") for sql in statements))
        self.assertTrue(any(sql.startswith("CREATE TABLE sys_user ") for sql in statements))
        self.assertTrue(any(sql.startswith("INSERT INTO sys_config ") for sql in statements))
        self.assertTrue(all(sql.startswith(("CREATE TABLE ", "INSERT INTO sys_config ")) for sql in statements))

    @patch("init_database.mysql_settings", return_value={"database": "existing"})
    @patch("init_database.open_database")
    def test_existing_database_is_not_reinitialized(self, connect, _settings):
        cur = connect.return_value.__enter__.return_value.cursor.return_value.__enter__.return_value
        cur.fetchone.return_value = ("sys_user",)
        with self.assertRaises(SystemExit):
            init_database.main()
        cur.execute.assert_called_once_with("SHOW TABLES")


class ImportSafetyTests(unittest.TestCase):
    @patch("import_data.load_arrow")
    def test_nonempty_targets_are_never_appended(self, load):
        cur = Mock()
        cur.fetchone.return_value = (1,)
        self.assertFalse(import_data.initialize_empty_tables(cur, list(import_data.TASKS), "."))
        load.assert_not_called()
        self.assertTrue(all(c.args[0].startswith("SELECT") for c in cur.execute.call_args_list))

    @patch("import_data.load_data", side_effect=[1, 0])
    @patch("import_data.write_csv")
    @patch("import_data.load_arrow")
    @patch("data_config.open_database")
    def test_late_row_count_mismatch_rolls_back_all_new_tables(self, connect, _load, _write, _insert):
        _load.return_value.__len__.return_value = 1
        conn = connect.return_value.__enter__.return_value
        cur = conn.cursor.return_value.__enter__.return_value
        cur.fetchone.side_effect = [("old-version",), None, None]
        with patch("sys.argv", ["import_data.py", "--only", "university,ranking"]):
            with self.assertRaisesRegex(ValueError, "实际写入"):
                import_data.main()
        conn.commit.assert_not_called()
        conn.rollback.assert_called_once()

    def test_incomplete_special_imports_stop_before_any_delete(self):
        cur = Mock()
        with self.assertRaisesRegex(ValueError, "数量异常"):
            sz.save_records(cur, [])
        cur.execute.assert_not_called()
        with self.assertRaisesRegex(ValueError, "数量异常"):
            gd.build_and_check({}, [], {})
        with self.assertRaisesRegex(ValueError, "累计人数"):
            gd.build_score_rows([(699, (1, 3, 1, 1))], "物理类")

    def test_codes_keep_leading_zeros(self):
        self.assertEqual(import_data.clean_code("001"), "001")
        self.assertEqual(import_data.clean_code("001.0"), "001")


class Cursor(sqlite3.Cursor):
    """将 PyMySQL 参数标记替换为 SQLite 的问号。"""

    def execute(self, sql, parameters=()):
        return super().execute(sql.replace("%s", "?"), parameters)

    def executemany(self, sql, parameters):
        return super().executemany(sql.replace("%s", "?"), parameters)


class DataRepairTests(unittest.TestCase):
    def setUp(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        self.cur = db.cursor(Cursor)
        self.cur.executescript("""
            CREATE TABLE score_ranking(id INTEGER PRIMARY KEY, score TEXT, score_value INTEGER);
            INSERT INTO score_ranking VALUES (1, '670~750', NULL), (2, '641～750', NULL),
                                             (3, '669', 669), (4, '未知', NULL);
            CREATE TABLE major_admission_score(province, exam_year, category, batch);
            INSERT INTO major_admission_score VALUES ('广东', 2026, '物理类', '本科批'),
                                                     ('广东', 2026, '物理类', '本科批'),
                                                     ('广东', 2026, '历史类', '本科批');
            CREATE TABLE score_filter_options(province, exam_year, dim, value, cnt);
            INSERT INTO score_filter_options VALUES ('广东', 2025, 'category', '物理类', 55),
                                                    ('广东', 2026, 'category', '旧科类', 42);
        """)

    def test_score_band_parser(self):
        for value, expected in [(600, 600), (600.0, 600), ("670~750", 670), ("641 ～ 750", 641),
                                ("800-900", 800), ("900—800", 800), ("", None), (None, None)]:
            with self.subTest(value=value):
                self.assertEqual(score_value(value), expected)

    def test_preview_does_not_write(self):
        before = self.cur.connection.total_changes
        self.assertEqual(repair(self.cur), (2, True))
        self.assertEqual(self.cur.connection.total_changes, before)

    @patch("import_gd2026.publish_version")
    @patch("import_gd2026.mark_coverage")
    def test_guangdong_repeat_import_keeps_other_batches(self, coverage, publish):
        self.cur.executescript("""
            DROP TABLE score_ranking;
            CREATE TABLE score_ranking(id INTEGER PRIMARY KEY, exam_year,category,batch,control_line,score,score_value,
                segment_count,cumulative_count,rank_range,historical_score,province);
            CREATE TABLE school_admission_score(id INTEGER PRIMARY KEY, exam_year,school_name,school_code,category,batch,enroll_type,
                major_group,subject_requirement,enroll_count,min_score,min_rank,batch_line_diff,school_province,
                school_nature,is_985,is_211,province,plan_count,filed_count);
            INSERT INTO school_admission_score(exam_year,province,category,batch)
                VALUES(2026,'广东','物理类','专科批'),(2025,'广东','物理类','本科批'),
                      (2026,'广东','物理类','本科批');
        """)
        segments = gd.build_score_rows([(699, (2, 2, 2, 2))], "物理类")
        admissions = gd.build_school_rows([("10000", "甲大学", "211", "6", "6", "611", "4000")], "物理类", {})
        gd.save_rows(self.cur, segments, admissions)
        self.cur.execute("UPDATE school_admission_score SET subject_requirement='补录', min_rank=1 WHERE school_name='甲大学'")
        gd.save_rows(self.cur, segments, admissions)
        self.assertEqual(self.cur.execute("SELECT subject_requirement,min_rank FROM school_admission_score "
                                          "WHERE school_name='甲大学'").fetchone(), ("补录", 4000))
        self.assertEqual(self.cur.execute("SELECT COUNT(*) FROM score_ranking").fetchone()[0], 2)
        self.assertCountEqual(self.cur.execute("SELECT exam_year,batch FROM school_admission_score").fetchall(),
                              [(2026, "本科批"), (2026, "本科批"), (2025, "本科批"), (2026, "专科批")])
        self.assertEqual(coverage.call_count, 4)
        self.assertEqual(publish.call_count, 2)

    @patch("import_2026_major_szu.EXPECTED", {"物理类": 1})
    @patch("import_2026_major_szu.EXPECTED_GROUPS", {"物理类": (1, 30)})
    @patch("import_2026_major_szu.lock_dataset")
    @patch("import_2026_major_szu.mark_coverage")
    @patch("import_2026_major_szu.publish_version")
    def test_reimport_preserves_supplementary_majors_fields_and_other_schools(self, _version, _coverage, _lock):
        self.cur.executescript("""
            DROP TABLE major_admission_score;
            CREATE TABLE major_admission_score(id INTEGER PRIMARY KEY, exam_year,school_name,school_code,
                category,batch,major_name,major_code,major_group,major_note,subject_requirement,enroll_count,
                min_score,min_rank,school_province,school_nature,is_985,is_211,province);
            CREATE TABLE school_admission_score(id INTEGER PRIMARY KEY,exam_year,province,school_name,
                school_code,category,batch,major_group,enroll_count);
            INSERT INTO school_admission_score VALUES (1,2026,'广东','深圳大学','10590','物理类','本科批','（230）',NULL);
            INSERT INTO major_admission_score(exam_year,school_name,category,batch,major_name,province)
                VALUES(2026,'深圳大学','物理类','本科批','补录专业','广东'),
                      (2026,'乙大学','物理类','本科批','计算机','广东');
        """)
        record = ("物理类", 230, "计算机学院", "计算机", 30, 625, 9999, None)
        sz.save_records(self.cur, [record])
        self.cur.execute("UPDATE major_admission_score SET major_code='023', enroll_count=20 WHERE id=3")
        sz.save_records(self.cur, [record])
        self.assertEqual(self.cur.execute("SELECT COUNT(*) FROM major_admission_score").fetchone()[0], 3)
        self.assertEqual(self.cur.execute("SELECT major_code,enroll_count FROM major_admission_score WHERE id=3")
                         .fetchone(), ("023", 20))
        self.assertEqual(self.cur.execute("SELECT cnt FROM score_filter_options WHERE exam_year=2026 AND dim='category'")
                         .fetchone()[0], 3)

    def test_apply_is_scoped_and_idempotent(self):
        self.assertEqual(repair(self.cur, apply=True), (2, True))
        self.assertEqual(self.cur.execute("SELECT score_value FROM score_ranking ORDER BY id").fetchall(),
                         [(670,), (641,), (669,), (None,)])
        self.assertCountEqual(self.cur.execute("SELECT * FROM score_filter_options").fetchall(), [
            ("广东", 2025, "category", "物理类", 55),
            ("广东", 2026, "category", "物理类", 2),
            ("广东", 2026, "category", "历史类", 1),
            ("广东", 2026, "batch", "本科批", 3)
        ])
        before = self.cur.connection.total_changes
        self.assertEqual(repair(self.cur, apply=True), (0, False))
        self.assertEqual(self.cur.connection.total_changes, before)


if __name__ == "__main__":
    unittest.main()
