"""新疆及西藏按类别补录控制线的离线回归。"""
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import import_xj_controls as xj
import import_xz_controls as xz
from control_line_data import supplement
from test_data_repairs import Cursor


class ControlTests(unittest.TestCase):
    def test_tibet_keeps_year_specific_labels(self):
        lines = xz.controls()
        self.assertEqual(sum(map(len, lines.values())), 60)
        self.assertEqual(lines[2022][0][:6], ("西藏", 2022, "文科", "重点本科", "少数民族", 340))
        self.assertEqual(lines[2026][-1][:6], ("西藏", 2026, "理科", "专科批", "B类考生", 195))
        self.assertEqual({r[4]: r[5] for r in lines[2025] if r[2:4] == ("理科", "本科二批")},
                         {"A类考生": 266, "B类考生": 305})

    def test_declared_scores_only(self):
        self.assertEqual([len(xj.controls(y)) for y in xj.LINES], [18, 12, 12, 12, 12])
        self.assertFalse(any("民族语文" in r[4] for r in xj.controls(2023)))
        self.assertTrue(all("参考" in r[3] for y in xj.LINES for r in xj.controls(y) if r[5] == 140))
        self.assertEqual({r[4]: r[5] for r in xj.controls(2025)
                          if r[2:4] == ("文科", "本科一批")}, {"普通类": 451, "单列类": 382})
        self.assertEqual({r[4]: r[5] for r in xj.controls(2026)
                          if r[2:4] == ("理科", "本科一批")}, {"普通类": 468, "单列类": 391})

    def test_cached_attachment_must_match_verified_source(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(xj, "CACHE", Path(tmp)):
            (Path(tmp) / "2025.jpg").write_bytes(b"unexpected")
            with self.assertRaisesRegex(ValueError, "校验失败"):
                xj.checked_source(2025)

    def test_duplicate_is_noop_and_conflict_stops(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        cur = db.cursor(Cursor)
        cur.execute("""CREATE TABLE official_control_line(province,exam_year,category,batch,plan_type,
            control_line,source_url,PRIMARY KEY(province,exam_year,category,batch,plan_type))""")
        rows = xj.controls(2025)
        self.assertEqual(supplement(cur, "新疆", 2025, rows), 12)
        self.assertEqual(supplement(cur, "新疆", 2025, rows), 0)
        with self.assertRaisesRegex(ValueError, "范围"):
            supplement(cur, "西藏", 2025, rows)
        cur.execute("UPDATE official_control_line SET control_line=100 WHERE plan_type='单列类'")
        with self.assertRaisesRegex(ValueError, "冲突"):
            supplement(cur, "新疆", 2025, rows)
        self.assertEqual(cur.execute("SELECT COUNT(*) FROM official_control_line").fetchone()[0], 12)


if __name__ == "__main__":
    unittest.main()
