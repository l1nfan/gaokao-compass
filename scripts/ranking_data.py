"""一分一段分数解析与专业录取增量导入后的筛选选项维护。"""
import re

SCORE_BAND = re.compile(r"(\d{1,3})(?:\.0+)?(?:\s*[-~～—–至]\s*(\d{1,3})(?:\.0+)?)?")


def score_value(score):
    """兼容 600、600.0、698-750、670~750 等形式，区间按下限索引。"""
    match = SCORE_BAND.fullmatch(str(score).strip())
    if not match:
        return None
    low, high = match.groups()
    return min(int(low), int(high)) if high else int(low)


def sync_score_options(cur, province, year, *, apply):
    """在调用方事务内刷新一个省份年份的科类、批次，明细未变时不写库。"""
    scope = (province, year)
    cur.execute("""SELECT 'category', category, COUNT(*) FROM major_admission_score
                   WHERE province=%s AND exam_year=%s AND category IS NOT NULL GROUP BY category
                   UNION ALL
                   SELECT 'batch', batch, COUNT(*) FROM major_admission_score
                   WHERE province=%s AND exam_year=%s AND batch IS NOT NULL AND batch <> ''
                   GROUP BY batch""", scope + scope)
    required = set(cur.fetchall())
    where = "province=%s AND exam_year=%s AND dim IN ('category', 'batch')"
    cur.execute(f"SELECT dim, value, cnt FROM score_filter_options WHERE {where}", scope)
    if set(cur.fetchall()) == required:
        return False
    if apply:
        cur.execute(f"DELETE FROM score_filter_options WHERE {where}", scope)
        if required:
            cur.executemany("""INSERT INTO score_filter_options (province, exam_year, dim, value, cnt)
                               VALUES (%s,%s,%s,%s,%s)""", [scope + row for row in sorted(required)])
    return True
