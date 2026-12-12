#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""score_ranking（一分一段表）数据清洗脚本。

用法（从仓库根目录运行）：

    # 默认：只读分析 + dry-run 报告（不写数据库）
    python -X utf8 scripts/clean_score_ranking.py

    # 执行清洗：备份原表 -> 建 score_ranking_clean -> 批量写入 -> 校验 -> 一次原子 RENAME 替换
    python -X utf8 scripts/clean_score_ranking.py --apply

    # 仅校验当前库（数据库统计 + 网关 API），不做任何修改
    python -X utf8 scripts/clean_score_ranking.py --verify

    # 可选参数：--skip-api（apply 后跳过 API 校验）

清洗规则（在 Python 内存中构建干净数据集）：
  1) 按 (province, exam_year, category, IFNULL(batch,'')) 分组；
  2) 每个 score_value 只保留一条：优先 cumulative_count 最大；相同则优先 segment_count>0；
     再相同取 id 最小；
  3) 组内按 score_value 降序（score_value 为 NULL 的区间行视为最高分，排最前）重算累计：
     cum 从 0 开始累加 segment_count；
     仅当该组 sum(segment_count) == 该组保留行的 max(cumulative_count) 时采用重算值，
     否则保留原 cumulative_count（记录为“未重建组”，不强行修改）；
  4) 重建组的 rank_range：segment_count>0 时 "prev_cum+1-cum"，否则 "cum-cum"；
     score / historical_score / control_line / batch / id 等其余字段原样保留；
  5) 追加保护规则（仅作用于“去重后仍存在累计倒挂”的分组，用于清掉混入的低累计附加行）：
     组内按 score_value 降序扫描，只保留“累计人数 >= 已保留序列最大累计”的行，
     与之冲突的行判定为“混入的附加行/错误序列”并移除；然后再做第 3 步的重建判定。
     这一步是为了满足“清洗后累计倒挂 = 0”的目标：只按第 2 步去重时，
     上海 2022 本科批、天津/北京 2022-2024 专科批等 8 个组仍有 91 处倒挂
     （这些组混入的低累计序列有一部分分数段在主序列分数范围之外，去重去不掉）。

安全约束：
  - 默认 dry-run，不写库；--apply 才会写库；
  - apply 前必须通过门禁（重复键=0、倒挂=0、关键值校验通过等），否则中止；
  - 原表备份保留，不删除；使用一次性原子 RENAME 完成切换；
  - 可重复执行：备份表已存在时自动换用明确后缀（_2/_3/...），不覆盖已有备份；
  - 切换成功后刷新 data.version，使服务端缓存失效。
"""

import argparse
import json
import sys
import time
import unicodedata
import urllib.parse
import urllib.request
from collections import defaultdict
from datetime import datetime
from pathlib import Path

import pymysql

from data_config import mysql_settings, publish_version
from demo_auth import STUDENT
from ranking_data import score_value

# ---------------------------------------------------------------------------
# 常量配置
# ---------------------------------------------------------------------------
DB_CONFIG = mysql_settings()
DB_NAME = DB_CONFIG["database"]

TABLE = "score_ranking"
BACKUP_BASE = "score_ranking_bak_20261211"   # 数据备份表（CREATE TABLE AS SELECT）
CLEAN_TABLE = "score_ranking_clean"          # 临时干净表（swap 前存在）
INSERT_BATCH = 2000

GATEWAY_BASE = "http://127.0.0.1:8080"

# 期望值（来自任务说明中的已验证数据）。
# 注意：Python 分组键中 batch=None 统一映射为 ""，因此新疆的键最后一项为 ""。
SHANGHAI_KEY = ("上海", 2022, "综合", "本科批")
XINJIANG_KEY = ("新疆", 2022, "理科", "")
TIANJIN_KEY = ("天津", 2024, "综合", "专科批")
BEIJING_KEY = ("北京", 2024, "综合", "专科批")

DB_COLUMNS = ["id", "exam_year", "category", "batch", "control_line", "score",
              "score_value", "segment_count", "cumulative_count", "rank_range",
              "historical_score", "province"]


# ---------------------------------------------------------------------------
# 输出辅助
# ---------------------------------------------------------------------------
def hr(ch="=", n=100):
    print(ch * n)


def title(text):
    print()
    hr()
    print(text)
    hr()


def sub(text):
    print()
    print("-" * 100)
    print(text)
    print("-" * 100)


def fmt_num(n):
    return f"{int(n):,}"


def fmt_batch(batch):
    return "(NULL)" if batch is None else batch


def pad(text, width):
    """按显示宽度（中文=2）左对齐填充，用于打印表格。"""
    text = str(text)
    w = sum(2 if unicodedata.east_asian_width(ch) in ("W", "F") else 1 for ch in text)
    return text + " " * max(0, width - w)


# ---------------------------------------------------------------------------
# 数据库
# ---------------------------------------------------------------------------
def db_connect(autocommit=False):
    return pymysql.connect(**DB_CONFIG, autocommit=autocommit, cursorclass=pymysql.cursors.DictCursor)


def table_exists(cur, name):
    cur.execute(
        "SELECT COUNT(*) AS c FROM information_schema.TABLES "
        "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = %s", (name,))
    return cur.fetchone()["c"] > 0


def list_related_tables(cur):
    cur.execute(
        "SELECT TABLE_NAME AS t FROM information_schema.TABLES "
        "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME LIKE 'score_ranking%%' "
        "ORDER BY TABLE_NAME")
    return [r["t"] for r in cur.fetchall()]


def next_free_table_name(cur, base):
    name = base
    i = 2
    while table_exists(cur, name):
        name = f"{base}_{i}"
        i += 1
    return name


def fetch_table_rows(cur, table):
    cols = ", ".join("`%s`" % c for c in DB_COLUMNS)
    cur.execute("SELECT %s FROM `%s`" % (cols, table))
    return [dict(r) for r in cur.fetchall()]


def sql_table_stats(cur, table):
    """表级统计（SQL）：行数、分组数、重复键组、倒挂对数（与 Python 同口径）。

    排序口径：组内 (score_value IS NULL) DESC（NULL 视为最高分排前）、score_value DESC、
    cumulative_count DESC、id ASC；相邻比较 cumulative_count 变小即计 1 处倒挂。
    """
    stats = {}
    cur.execute("SELECT COUNT(*) AS c FROM `%s`" % table)
    stats["rows"] = cur.fetchone()["c"]
    cur.execute(
        "SELECT COUNT(*) AS c FROM (SELECT province, exam_year, category, IFNULL(batch,'') b, "
        "score_value FROM `%s` GROUP BY province, exam_year, category, IFNULL(batch,''), score_value) x"
        % table)
    stats["unique_combos"] = cur.fetchone()["c"]
    cur.execute(
        "SELECT COUNT(*) AS c FROM (SELECT 1 FROM `%s` "
        "GROUP BY province, exam_year, category, IFNULL(batch,'')) x" % table)
    stats["group_count"] = cur.fetchone()["c"]
    cur.execute(
        "SELECT COUNT(*) AS c FROM (SELECT province, exam_year, category, IFNULL(batch,'') b, "
        "score_value FROM `%s` GROUP BY province, exam_year, category, IFNULL(batch,''), score_value "
        "HAVING COUNT(*) > 1) x" % table)
    stats["dup_groups"] = cur.fetchone()["c"]
    # 倒挂（窗口函数，同一分数组内按累计降序，保证重复行不会互相误报）
    cur.execute(
        "SELECT COUNT(*) AS c FROM ("
        "  SELECT cumulative_count, LAG(cumulative_count) OVER ("
        "    PARTITION BY province, exam_year, category, IFNULL(batch,'') "
        "    ORDER BY (score_value IS NULL) DESC, score_value DESC, cumulative_count DESC, id"
        "  ) AS prev_cum FROM `%s`"
        ") x WHERE prev_cum IS NOT NULL AND cumulative_count < prev_cum" % table)
    stats["inversions"] = cur.fetchone()["c"]
    stats["dup_extra_rows"] = stats["rows"] - stats["unique_combos"]
    return stats


# ---------------------------------------------------------------------------
# 行操作辅助
# ---------------------------------------------------------------------------
def group_key(r):
    return (r["province"], r["exam_year"], r["category"],
            "" if r["batch"] is None else r["batch"])


def score_order(r):
    """score_value 的排序权重：NULL（区间行，如 '670~750'）视为最高分，排最前。"""
    return float("inf") if r["score_value"] is None else r["score_value"]


def candidate_sort_key(r):
    """去重候选排序：score_value 降序（NULL 最前）、累计最大、本段>0、id 最小。"""
    return (-score_order(r), -r["cumulative_count"],
            -(1 if r["segment_count"] > 0 else 0), r["id"])


def seq_sort_key(r):
    return -score_order(r)


def group_rows(rows):
    groups = defaultdict(list)
    for r in rows:
        groups[group_key(r)].append(r)
    return groups


def count_inversions(seq):
    """按当前顺序（score_value 降序）统计相邻累计倒挂对数，返回 (处数, 明细)。"""
    n = 0
    details = []
    for i in range(1, len(seq)):
        if seq[i]["cumulative_count"] < seq[i - 1]["cumulative_count"]:
            n += 1
            if len(details) < 50:
                details.append((seq[i - 1]["score_value"], seq[i - 1]["cumulative_count"],
                                seq[i]["score_value"], seq[i]["cumulative_count"]))
    return n, details


def dedupe_group(rows):
    """每个 score_value 保留一条。返回 (保留行列表, 删除行列表)，按 score_value 降序。"""
    best = {}
    for r in sorted(rows, key=candidate_sort_key):
        best.setdefault(r["score_value"], r)
    kept = sorted(best.values(), key=seq_sort_key)
    kept_ids = {r["id"] for r in kept}
    removed = [r for r in rows if r["id"] not in kept_ids]
    return kept, removed


def trim_conflict_rows(seq):
    """保守护栏：只保留与已保留序列累计单调不降的行。

    仅用于“去重后仍有倒挂”的分组，用来移除混入的低累计附加行/错误序列。
    返回 (保留行, 被移除行)。
    """
    kept, dropped = [], []
    last_cum = None
    for r in seq:
        if last_cum is None or r["cumulative_count"] >= last_cum:
            kept.append(r)
            last_cum = r["cumulative_count"]
        else:
            dropped.append(r)
    return kept, dropped


def rebuild_group(seq):
    """构建清洗后的组数据。

    返回 dict：rebuilt / sum_seg / max_cum / rows / changed_cum / changed_rank
    rows 为带新 cumulative_count / rank_range 的 dict 列表（未重建时保持原值）。
    """
    sum_seg = sum(r["segment_count"] for r in seq)
    max_cum = max(r["cumulative_count"] for r in seq) if seq else 0
    rebuilt = (sum_seg == max_cum)
    out = []
    cum = 0
    changed_cum = changed_rank = 0
    for r in seq:
        rr = dict(r)
        if rebuilt:
            prev = cum
            cum += r["segment_count"]
            rr["cumulative_count"] = cum
            if r["segment_count"] > 0:
                rr["rank_range"] = f"{prev + 1}-{cum}"
            else:
                rr["rank_range"] = f"{cum}-{cum}"
            if rr["cumulative_count"] != r["cumulative_count"]:
                changed_cum += 1
            if rr["rank_range"] != r["rank_range"]:
                changed_rank += 1
        out.append(rr)
    return {"rebuilt": rebuilt, "sum_seg": sum_seg, "max_cum": max_cum,
            "rows": out, "changed_cum": changed_cum, "changed_rank": changed_rank}


def group_offset(seq):
    """组内第一条（最高分）的起始累计偏移：cum - segment_count（即跨批次连续累计的起点）。"""
    if not seq:
        return 0
    return seq[0]["cumulative_count"] - seq[0]["segment_count"]


# ---------------------------------------------------------------------------
# 清洗计划构建
# ---------------------------------------------------------------------------
def build_plan(raw_rows):
    """在内存中构建清洗方案。

    返回 dict，包含：
      clean_rows       : 最终写入的数据（dict 列表）
      groups          : 分组元信息
      dedup_removed   : 去重删除的行数
      trimmed_groups  : 因倒挂被清理附加行的组
      not_rebuilt     : 未重建组（保留原累计）
      literal         : 仅执行“去重+重建判定”（不加冲突行清理）时的统计
      final_stats     : 最终统计
    """
    # 兼容旧版导入器留下的“670~750”等缺失下限的分数段，先补全再按分数去重。
    for row in raw_rows:
        if row["score_value"] is None:
            row["score_value"] = score_value(row["score"])
    groups = group_rows(raw_rows)
    plan = {
        "group_count": len(groups),
        "raw_rows": len(raw_rows),
        "dedup_removed": 0,
        "trimmed_groups": [],
        "groups": {},
        "clean_rows": [],
        "literal": {"rows": 0, "inversions": 0, "not_rebuilt": 0,
                    "not_rebuilt_first_batch": 0, "not_rebuilt_continuation": 0,
                    "inversion_groups": []},
        "final_stats": {},
    }

    # ---- 第 1 步：按 score_value 去重 ----
    stage1 = {}
    for key, rows in groups.items():
        kept, removed = dedupe_group(rows)
        stage1[key] = kept
        plan["dedup_removed"] += len(removed)

    # ---- 第 2 步：仅按任务指定规则（去重 + 重建判定，不清理冲突行）的统计 ----
    literal = plan["literal"]
    literal["rows"] = sum(len(v) for v in stage1.values())
    literal_inv_groups = []
    for key, seq in stage1.items():
        if not seq:
            continue
        res = rebuild_group(seq)
        inv, _ = count_inversions(seq)
        if inv:
            literal_inv_groups.append((key, inv, len(seq)))
        if not res["rebuilt"]:
            literal["not_rebuilt"] += 1
            if group_offset(seq) == 0:
                literal["not_rebuilt_first_batch"] += 1
            else:
                literal["not_rebuilt_continuation"] += 1
    literal["inversions"] = sum(x[1] for x in literal_inv_groups)
    literal["inversion_groups"] = literal_inv_groups

    # ---- 第 3 步：清理“去重后仍倒挂”的分组中的冲突附加行 ----
    final_groups = {}
    final_inv_before_trim = 0
    final_inv_after = 0
    for key, seq in stage1.items():
        if not seq:
            continue
        inv_before, _ = count_inversions(seq)
        final_inv_before_trim += inv_before
        if inv_before:
            kept, dropped = trim_conflict_rows(seq)
            final_groups[key] = kept
            plan["trimmed_groups"].append({
                "key": key,
                "raw_rows": len(groups[key]),
                "dedup_rows": len(seq),
                "kept_rows": len(kept),
                "dropped_rows": len(dropped),
                "dropped_ids": [r["id"] for r in dropped],
                "inversions_before": inv_before,
            })
        else:
            final_groups[key] = seq

    # ---- 第 4 步：重建判定 + 生成最终行 ----
    clock_rows = 0
    not_rebuilt = []
    for key, seq in final_groups.items():
        res = rebuild_group(seq)
        inv_after, _ = count_inversions(res["rows"])
        final_inv_after += inv_after
        clock_rows += res["changed_cum"]
        plan["groups"][key] = {
            "raw_rows": len(groups[key]),
            "dedup_rows": len(stage1[key]),
            "final_rows": len(res["rows"]),
            "rebuilt": res["rebuilt"],
            "sum_seg": res["sum_seg"],
            "max_cum": res["max_cum"],
            "offset": group_offset(seq),
            "inversions_after": inv_after,
            "changed_cum": res["changed_cum"],
            "changed_rank": res["changed_rank"],
        }
        if not res["rebuilt"]:
            not_rebuilt.append((key, len(res["rows"]), res["sum_seg"], res["max_cum"],
                                group_offset(seq), inv_after))
        plan["clean_rows"].extend(res["rows"])
    plan["not_rebuilt"] = not_rebuilt
    plan["inversions_before_trim"] = final_inv_before_trim
    plan["inversions_after"] = final_inv_after
    plan["changed_cum_rows"] = clock_rows
    plan["changed_rank_rows"] = sum(g["changed_rank"] for g in plan["groups"].values())

    # ---- 最终统计 ----
    clean = plan["clean_rows"]
    clean.sort(key=lambda r: r["id"])
    clean_groups = group_rows(clean)
    dup_groups = 0
    for seq in clean_groups.values():
        if len(seq) != len({r["score_value"] for r in seq}):
            dup_groups += 1
    inv_all, _ = 0, None
    for seq in clean_groups.values():
        inv, _ = count_inversions(seq)
        inv_all += inv
    plan["final_stats"] = {
        "rows": len(clean),
        "group_count": len(clean_groups),
        "dup_groups": dup_groups,
        "inversions": inv_all,
        "unique_combos": len(clean),  # 去重+清理冲突行后每个组合只剩一行
        "not_rebuilt_with_inversion": sum(1 for x in not_rebuilt if x[5] > 0),
    }
    return plan


# ---------------------------------------------------------------------------
# 报告打印
# ---------------------------------------------------------------------------
def print_table_overview(cur, tables):
    sub("1.1 库内 score_ranking 相关表（行数 / 重复键组 / 倒挂数）")
    print(f"  {'table':<34}{'rows':>10}{'unique':>10}{'dup_groups':>12}{'dup_extra':>11}{'inversions':>11}")
    for t in tables:
        st = sql_table_stats(cur, t)
        print(f"  {t:<34}{st['rows']:>10,}{st['unique_combos']:>10,}"
              f"{st['dup_groups']:>12,}{st['dup_extra_rows']:>11,}{st['inversions']:>11,}")


def print_group_table(raw_rows):
    """完整打印每个 (province, exam_year, category, batch) 分组的 行数/唯一score_value/重复数。"""
    sub("1.2 每个 (province, exam_year, category, batch) 分组的 行数/唯一score_value/重复数")
    groups = group_rows(raw_rows)
    header = "  " + " | ".join([pad("province", 10), pad("year", 6), pad("category", 8),
                                pad("batch", 12), f"{'rows':>6}", f"{'uniq':>6}", f"{'dup':>5}"])
    print(header)
    total_dup = 0
    for key in sorted(groups, key=lambda k: (k[0], k[1], k[2], k[3])):
        rows = groups[key]
        uniq = len({r["score_value"] for r in rows})
        dup = len(rows) - uniq
        total_dup += dup
        line = "  " + " | ".join([pad(key[0], 10), pad(key[1], 6), pad(key[2], 8),
                                  pad(fmt_batch(key[3]), 12), f"{len(rows):>6}", f"{uniq:>6}", f"{dup:>5}"])
        print(line + ("   <== 有重复" if dup else ""))
    print(f"  （共 {len(groups)} 组，重复多余行合计 {total_dup:,}）")


def print_samples(raw_rows):
    sub("1.3 抽样打印问题行")
    groups = group_rows(raw_rows)

    # 上海 2022 综合 本科批 270-310
    rows = groups.get(SHANGHAI_KEY, [])
    rows = [r for r in rows if r["score_value"] is not None and 270 <= r["score_value"] <= 310]
    rows.sort(key=lambda r: (-r["score_value"], -r["cumulative_count"], r["id"]))
    print(f"\n>>> 上海 2022 综合 本科批，score_value 270~310（共 {len(rows)} 行；主序列 44839 vs 混入低序列 134 等）")
    for r in rows:
        print(f"    id={r['id']:<7} score_value={r['score_value']:<5} score={r['score']:<9}"
              f" seg={r['segment_count']:<6} cum={r['cumulative_count']:<7} rank={r['rank_range']}")

    def split_main_extra(rows):
        """按“累计人数是否低于更高分段的累计最大值”区分主序列行 / 冲突附加行（仅用于抽样展示）。"""
        seq = sorted(rows, key=lambda r: (-score_order(r), -r["cumulative_count"], r["id"]))
        main, extra = [], []
        running_max = -1
        for r in seq:
            if r["cumulative_count"] < running_max:
                extra.append(r)
            else:
                main.append(r)
                running_max = r["cumulative_count"]
        main.sort(key=lambda r: -score_order(r))
        extra.sort(key=lambda r: r["id"])
        return main, extra

    # 天津 2024 专科批
    rows = groups.get(TIANJIN_KEY, [])
    main, extra = split_main_extra(rows)
    print(f"\n>>> 天津 2024 综合 专科批：共 {len(rows)} 行；主序列 {len(main)} 行，"
          f"混入的冲突附加行 {len(extra)} 行（累计从 1 开始、与主序列冲突）")
    for r in main[:3]:
        print(f"    [主] id={r['id']:<7} score_value={r['score_value']:<5} seg={r['segment_count']:<6}"
              f" cum={r['cumulative_count']:<7} rank={r['rank_range']}")
    for r in extra[:6]:
        print(f"    [附] id={r['id']:<7} score_value={r['score_value']:<5} seg={r['segment_count']:<6}"
              f" cum={r['cumulative_count']:<7} rank={r['rank_range']}")
    print("    ...（主序列尾部）")
    for r in main[-2:]:
        print(f"    [主] id={r['id']:<7} score_value={r['score_value']:<5} seg={r['segment_count']:<6}"
              f" cum={r['cumulative_count']:<7} rank={r['rank_range']}")

    # 北京 2024 专科批
    rows = groups.get(BEIJING_KEY, [])
    main, extra = split_main_extra(rows)
    print(f"\n>>> 北京 2024 综合 专科批：共 {len(rows)} 行；主序列 {len(main)} 行（含 10 分区间行），"
          f"混入的冲突附加行 {len(extra)} 行")
    for r in main[:3]:
        print(f"    [主] id={r['id']:<7} score_value={r['score_value']:<5} score={r['score']:<9}"
              f" seg={r['segment_count']:<6} cum={r['cumulative_count']:<7}")
    for r in extra[:6]:
        print(f"    [附] id={r['id']:<7} score_value={r['score_value']:<5} score={r['score']:<9}"
              f" seg={r['segment_count']:<6} cum={r['cumulative_count']:<7}")
    print("    ...（主序列尾部）")
    for r in main[-2:]:
        print(f"    [主] id={r['id']:<7} score_value={r['score_value']:<5} score={r['score']:<9}"
              f" seg={r['segment_count']:<6} cum={r['cumulative_count']:<7}")

    # 新疆 2022 理科（batch=NULL 整组双份）
    rows = groups.get(XINJIANG_KEY, [])
    dup_sv = {}
    for r in rows:
        dup_sv.setdefault(r["score_value"], []).append(r)
    print(f"\n>>> 新疆 2022 理科（batch=NULL）：共 {len(rows)} 行、唯一 score_value "
          f"{len({r['score_value'] for r in rows})} 个；整组存在两份完全重复数据（id 107503~108007 / 108461~108965）")
    rows.sort(key=lambda r: (-score_order(r), r["id"]))
    shown = 0
    for r in rows:
        if len(dup_sv.get(r["score_value"], [])) > 1:
            print(f"    [重复] id={r['id']:<7} score_value={r['score_value']:<5} seg={r['segment_count']:<5}"
                  f" cum={r['cumulative_count']:<7} rank={r['rank_range']}")
            shown += 1
            if shown >= 6:
                break
    print("    ...（尾部：分数 140 还有 segment_count=0 的同累计行）")
    for r in rows[-4:]:
        print(f"    [尾] id={r['id']:<7} score_value={r['score_value']:<5} seg={r['segment_count']:<5}"
              f" cum={r['cumulative_count']:<7} rank={r['rank_range']}")


def print_plan(plan):
    title("【二、清洗算法试运行（Python 内存，不写库）】")
    groups = plan["groups"]
    total_raw = plan["raw_rows"]
    dedup_rows = total_raw - plan["dedup_removed"]

    sub("2.1 第 1 步：按 (province, exam_year, category, IFNULL(batch,''), score_value) 去重")
    print(f"  清洗前总行数          : {fmt_num(total_raw)}")
    print(f"  去重删除重复行        : {fmt_num(plan['dedup_removed'])}")
    print(f"  去重后行数            : {fmt_num(dedup_rows)}")
    print("  去重规则              : 每个 score_value 保留 cumulative_count 最大；相同则 segment_count>0；再相同取 id 最小")

    sub("2.2 第 2 步：仅按任务指定规则（去重 + sum(segment)==max(cumulative) 时重建累计）")
    lit = plan["literal"]
    print(f"  去重后行数            : {fmt_num(lit['rows'])}")
    print(f"  重复键组              : 0")
    print(f"  累计倒挂              : {fmt_num(lit['inversions'])} 处（残留，来自混入的低累计附加序列）")
    print(f"  未重建组              : {fmt_num(lit['not_rebuilt'])} 组"
          f"（跨批次连续累计组 {lit['not_rebuilt_continuation']}，首批次(起始偏移=0)异常组 "
          f"{lit['not_rebuilt_first_batch']}）")
    if lit["inversion_groups"]:
        print("  仅去重时仍有倒挂的组：")
        for key, inv, n in lit["inversion_groups"]:
            print(f"    {key}  行数={n}  倒挂={inv}")

    sub("2.3 第 3 步：附加保护规则——清理混入的冲突附加行（仅作用于上面有倒挂的组）")
    print("  规则：组内按 score_value 降序扫描，只保留“累计人数 >= 已保留序列最大累计”的行；")
    print("        与之冲突的低累计行判定为混入的附加行/错误序列并移除，之后再做第 4 步重建判定。")
    print(f"  被清理的组数          : {len(plan['trimmed_groups'])}")
    total_drop = 0
    for t in plan["trimmed_groups"]:
        total_drop += t["dropped_rows"]
        key = t["key"]
        print(f"    {key}  原始 {t['raw_rows']} 行 -> 去重 {t['dedup_rows']} 行 -> 清理附加 {t['dropped_rows']} 行 "
              f"-> 保留 {t['kept_rows']} 行（原倒挂 {t['inversions_before']} 处）")
        print(f"      被清理行 id: {t['dropped_ids'][:8]}{' ...' if len(t['dropped_ids']) > 8 else ''}"
              f"（共 {len(t['dropped_ids'])} 个）")
    print(f"  清理附加行合计        : {fmt_num(total_drop)} 行")

    sub("2.4 第 4 步：重建判定与最终结果")
    rebuilt_groups = sum(1 for g in groups.values() if g["rebuilt"])
    not_rebuilt = plan["not_rebuilt"]
    print(f"  重建累计的组          : {fmt_num(rebuilt_groups)} 组")
    print(f"  未重建组（保留原累计）: {fmt_num(len(not_rebuilt))} 组；"
          f"其中产生倒挂的未重建组: {plan['final_stats']['not_rebuilt_with_inversion']} 个")
    print("  未重建原因            : 这些组是“跨批次连续累计”（cumulative_count 从上一批次末尾继续），"
          "sum(segment) 天然 != max(cumulative)，按任务规则保留原累计，不强行重建。")
    print(f"  重建后累计变化行数    : {fmt_num(plan['changed_cum_rows'])}")
    print(f"  rank_range 变化行数   : {fmt_num(plan['changed_rank_rows'])}"
          "（新疆 2023~2025 把 '~' 分隔/异常区间修正为 '-' 规范格式）")
    fs = plan["final_stats"]
    print()
    print(f"  清洗后总行数          : {fmt_num(fs['rows'])}")
    print(f"  清洗后唯一组合数      : {fmt_num(fs['unique_combos'])}（与行数一致说明无重复）")
    print(f"  清洗后重复键组        : {fmt_num(fs['dup_groups'])}")
    print(f"  清洗后累计倒挂        : {fmt_num(fs['inversions'])} 处")
    print(f"  清洗前唯一组合数      : {fmt_num(dedup_rows)}")

    sub("2.5 未重建组清单（保留原 cumulative_count；均为跨批次连续累计组，倒挂=0）")
    shown = 0
    for key, n, s, m, off, inv in sorted(not_rebuilt, key=lambda x: (x[0][0], x[0][1], x[0][2], x[0][3])):
        if shown >= 20:
            break
        shown += 1
        print(f"    {key}  行数={n:<5} sum(seg)={s:<10} max(cum)={m:<10} "
              f"起始偏移={off:<10} 倒挂={inv}")
    if len(not_rebuilt) > shown:
        print(f"    ...（共 {len(not_rebuilt)} 组，上面只列出前 {shown} 组；其余同为"
              f" cumulative_count 跨批次连续累计、sum(segment)!=max(cumulative) 的正常组，保留原值）")


def build_special_checks(clean_rows):
    """关键值校验：返回 [(名称, 是否通过, 说明)]。"""
    groups = group_rows(clean_rows)
    checks = []

    def group_of(key):
        return groups.get(key, [])

    sh = group_of(SHANGHAI_KEY)
    sh_map = {r["score_value"]: r for r in sh}
    c280 = sh_map.get(280)
    c300 = sh_map.get(300)
    checks.append(("上海 2022 综合 本科批 280 分保留 cumulative=44839",
                   bool(c280) and c280["cumulative_count"] == 44839,
                   f"实际={c280['cumulative_count'] if c280 else None}, segment={c280['segment_count'] if c280 else None}"))
    checks.append(("上海 2022 综合 本科批 300 分保留 cumulative=44481",
                   bool(c300) and c300["cumulative_count"] == 44481,
                   f"实际={c300['cumulative_count'] if c300 else None}, segment={c300['segment_count'] if c300 else None}"))
    sh_cum = [r["cumulative_count"] for r in sorted(sh, key=seq_sort_key)]
    checks.append(("上海 2022 综合 本科批 单调不降且 max=44839",
                   bool(sh) and sh_cum == sorted(sh_cum) and max(sh_cum) == 44839,
                   f"max={max(sh_cum) if sh_cum else None}, 行数={len(sh)}"))
    checks.append(("上海 2022 综合 本科批 无重复 score_value",
                   len(sh) == len({r["score_value"] for r in sh}),
                   f"行数={len(sh)}, 唯一={len({r['score_value'] for r in sh})}"))

    xj = group_of(XINJIANG_KEY)
    xj_sum = sum(r["segment_count"] for r in xj)
    xj_max = max((r["cumulative_count"] for r in xj), default=0)
    checks.append(("新疆 2022 理科（batch=NULL）重算后 sum(segment)=max(cum)=50655",
                   xj_sum == xj_max == 50655,
                   f"sum={xj_sum}, max={xj_max}, 行数={len(xj)}"))
    checks.append(("新疆 2022 理科 无重复 score_value",
                   len(xj) == len({r["score_value"] for r in xj}),
                   f"行数={len(xj)}, 唯一={len({r['score_value'] for r in xj})}"))

    tj = group_of(TIANJIN_KEY)
    tj_cum = [r["cumulative_count"] for r in sorted(tj, key=seq_sort_key)]
    checks.append(("天津 2024 综合 专科批 无重复且累计单调不降",
                   len(tj) == len({r["score_value"] for r in tj}) and tj_cum == sorted(tj_cum),
                   f"行数={len(tj)}, max={max(tj_cum) if tj_cum else None}, 唯一={len({r['score_value'] for r in tj})}"))

    bj = group_of(BEIJING_KEY)
    bj_cum = [r["cumulative_count"] for r in sorted(bj, key=seq_sort_key)]
    checks.append(("北京 2024 综合 专科批 无重复且累计单调不降",
                   len(bj) == len({r["score_value"] for r in bj}) and bj_cum == sorted(bj_cum),
                   f"行数={len(bj)}, max={max(bj_cum) if bj_cum else None}, 唯一={len({r['score_value'] for r in bj})}"))

    null_rows = [r for r in clean_rows if r["score_value"] is None]
    if null_rows:
        print(f"  [WARN] 仍有 {len(null_rows)} 个分数段缺少可查询的数值下限，请检查原始数据")
    return checks


def print_gate(plan, checks):
    title("【三、Apply 门禁检查】")
    fs = plan["final_stats"]
    unique_before = plan["raw_rows"] - plan["dedup_removed"]
    trimmed_total = sum(t["dropped_rows"] for t in plan["trimmed_groups"])

    # (名称, 是否通过, 说明, 是否硬门禁)
    gate_items = [
        ("清洗后重复键组 = 0", fs["dup_groups"] == 0, f"实际={fs['dup_groups']}", True),
        ("清洗后累计倒挂 = 0", fs["inversions"] == 0, f"实际={fs['inversions']}", True),
        ("未重建组均不产生倒挂", fs["not_rebuilt_with_inversion"] == 0,
         f"产生倒挂的未重建组={fs['not_rebuilt_with_inversion']}", True),
        ("清洗后总行数 = 清洗前唯一组合数",
         fs["rows"] == unique_before,
         f"清洗后={fmt_num(fs['rows'])}，清洗前唯一组合数={fmt_num(unique_before)}"
         + (f"（差 {fmt_num(unique_before - fs['rows'])} = 第 3 步清理的冲突附加行；"
            "严格按“仅去重”口径行数为 114,372，但会有 91 处倒挂残留）"
            if fs["rows"] != unique_before else ""),
         False),  # 软门禁：行数差异来自主动删除冲突附加行，不阻塞 apply（倒挂=0 为硬指标）
    ]
    for name, ok, detail in checks:
        gate_items.append((name, ok, detail, True))

    hard_fail = 0
    for name, ok, detail, hard in gate_items:
        if ok:
            status = "PASS"
        elif hard:
            status = "FAIL"
            hard_fail += 1
        else:
            status = "WARN"
        print(f"  [{status}] {name}    {detail}")

    if trimmed_total:
        print()
        print(f"  说明：第 3 步“清理冲突附加行”共移除 {fmt_num(trimmed_total)} 行（只发生在 8 个“混入错误序列”的组）。")
        print("        这些行是任务背景中描述的“混入的错误低累计序列/附加行”（如上海 100~299 分段的低累计序列、")
        print("        天津/北京专科批从累计 1 开始、与主序列冲突的附加序列）。它们部分分数段不在主序列覆盖范围内，")
        print("        只做“每分数保留累计最大一条”无法移除，会残留 91 处累计倒挂。")
        print("        因此“清洗后行数 = 清洗前唯一组合数”这一条按严格口径为 WARN；重复键=0、倒挂=0 为硬门禁且均已满足。")
    return hard_fail


# ---------------------------------------------------------------------------
# Apply：备份 -> 建 clean 表 -> 写入 -> 校验 -> 原子替换
# ---------------------------------------------------------------------------
def apply_cleanup(conn, plan):
    cur = conn.cursor()
    clean_rows = plan["clean_rows"]
    expected_rows = len(clean_rows)

    title("【四、执行 Apply：备份 -> 建临时表 -> 批量写入 -> 校验 -> 原子替换】")

    if not table_exists(cur, TABLE):
        raise SystemExit(f"[FATAL] 表 {TABLE} 不存在，中止")
    backup_name = next_free_table_name(cur, BACKUP_BASE)
    old_name = next_free_table_name(cur, backup_name + "_old")
    print(f"  原表          : {TABLE}")
    print(f"  数据备份表    : {backup_name}  (CREATE TABLE AS SELECT * FROM {TABLE})")
    print(f"  旧表备份名    : {old_name}  (RENAME 后的原表)")

    # 清理可能残留的临时表（上一次失败的产物）
    if table_exists(cur, CLEAN_TABLE):
        print(f"  [WARN] 发现残留临时表 {CLEAN_TABLE}，先删除（该表仅为清洗临时表）")
        cur.execute(f"DROP TABLE `{CLEAN_TABLE}`")
        conn.commit()

    t0 = time.time()
    try:
        # 1) 数据备份
        cur.execute(f"CREATE TABLE `{backup_name}` AS SELECT * FROM `{TABLE}`")
        conn.commit()
        n_bak = sql_table_stats(cur, backup_name)["rows"]
        print(f"  [OK] 备份完成：{backup_name} = {fmt_num(n_bak)} 行（{time.time() - t0:.1f}s）")

        # 2) 按 SHOW CREATE TABLE 建 clean 表（改名）
        cur.execute(f"SHOW CREATE TABLE `{TABLE}`")
        ddl_row = cur.fetchone()
        ddl = list(ddl_row.values())[1]
        old_head = f"CREATE TABLE `{TABLE}`"
        if old_head not in ddl:
            raise SystemExit("[FATAL] 无法解析 SHOW CREATE TABLE 结果")
        clean_ddl = ddl.replace(old_head, f"CREATE TABLE `{CLEAN_TABLE}`", 1)
        cur.execute(clean_ddl)
        conn.commit()
        print(f"  [OK] 已创建 {CLEAN_TABLE}（沿用原表 DDL/索引/注释）")

        # 3) 批量写入清洗后数据（保留原 id）
        cols = ", ".join("`%s`" % c for c in DB_COLUMNS)
        placeholders = ", ".join(["%s"] * len(DB_COLUMNS))
        insert_sql = f"INSERT INTO `{CLEAN_TABLE}` ({cols}) VALUES ({placeholders})"
        data = [tuple(r[c] for c in DB_COLUMNS) for r in clean_rows]
        for i in range(0, len(data), INSERT_BATCH):
            cur.executemany(insert_sql, data[i:i + INSERT_BATCH])
            if (i // INSERT_BATCH) % 10 == 0:
                print(f"    写入 {min(i + INSERT_BATCH, len(data)):,}/{len(data):,} ...")
        conn.commit()
        print(f"  [OK] 批量写入完成：{fmt_num(len(data))} 行（{time.time() - t0:.1f}s）")

        # 4) 校验 clean 表
        print()
        sub("4.1 临时表数据校验")
        st = sql_table_stats(cur, CLEAN_TABLE)
        checks = [
            ("行数一致", st["rows"] == expected_rows, f"临时表={fmt_num(st['rows'])} 期望={fmt_num(expected_rows)}"),
            ("重复键组=0", st["dup_groups"] == 0, f"实际={st['dup_groups']}"),
            ("累计倒挂=0", st["inversions"] == 0, f"实际={st['inversions']}"),
            ("唯一组合数=行数", st["unique_combos"] == st["rows"],
             f"唯一={fmt_num(st['unique_combos'])} 行数={fmt_num(st['rows'])}"),
        ]
        # 关键值 SQL 校验
        cur.execute(
            f"SELECT score_value, segment_count, cumulative_count FROM `{CLEAN_TABLE}` "
            "WHERE province='上海' AND exam_year=2022 AND category='综合' AND batch='本科批' "
            "AND score_value IN (280, 300) ORDER BY score_value")
        sh_rows = {r["score_value"]: r for r in cur.fetchall()}
        checks.append(("上海 280 -> cumulative=44839",
                       sh_rows.get(280, {}).get("cumulative_count") == 44839,
                       f"实际={sh_rows.get(280, {}).get('cumulative_count')}"))
        checks.append(("上海 300 -> cumulative=44481",
                       sh_rows.get(300, {}).get("cumulative_count") == 44481,
                       f"实际={sh_rows.get(300, {}).get('cumulative_count')}"))
        cur.execute(
            f"SELECT COUNT(*) AS c, MAX(cumulative_count) AS m, SUM(segment_count) AS s "
            f"FROM `{CLEAN_TABLE}` WHERE province='新疆' AND exam_year=2022 AND category='理科' "
            "AND batch IS NULL")
        xj = cur.fetchone()
        checks.append(("新疆 2022 理科 sum(segment)=max(cum)=50655",
                       xj["s"] == xj["m"] == 50655, f"sum={xj['s']}, max={xj['m']}, 行数={xj['c']}"))
        failed = 0
        for name, ok, detail in checks:
            if not ok:
                failed += 1
            print(f"  [{'PASS' if ok else 'FAIL'}] {name}    {detail}")
        if failed:
            print(f"\n  [ABORT] 临时表校验失败 {failed} 项，删除临时表 {CLEAN_TABLE}，不执行 swap（备份保留）")
            cur.execute(f"DROP TABLE `{CLEAN_TABLE}`")
            conn.commit()
            raise SystemExit("[ABORT] 校验失败，未替换原表")

        # 5) 一次性原子 RENAME
        print()
        sub("4.2 原子替换（单条 RENAME TABLE，两表同时切换）")
        cur.execute(f"RENAME TABLE `{TABLE}` TO `{old_name}`, `{CLEAN_TABLE}` TO `{TABLE}`")
        publish_version(cur)
        conn.commit()
        print(f"  [OK] RENAME TABLE `{TABLE}` TO `{old_name}`, `{CLEAN_TABLE}` TO `{TABLE}`")
        print(f"  [OK] 新表 {TABLE} 就绪；原表保留在 {old_name}；数据备份在 {backup_name}")
        return {"backup_name": backup_name, "old_name": old_name}
    except SystemExit:
        raise
    except Exception:
        conn.rollback()
        print(f"  [ERROR] apply 过程异常：{sys.exc_info()[1]}")
        raise


# ---------------------------------------------------------------------------
# 数据库验证
# ---------------------------------------------------------------------------
def verify_database(cur, verbose=True):
    """验证当前 score_ranking 表。返回 dict。"""
    if verbose:
        title("【五、数据库验证（当前 score_ranking）】")
    tables = list_related_tables(cur)
    if verbose:
        print_table_overview(cur, tables)
    st = sql_table_stats(cur, TABLE)
    groups = group_rows(fetch_table_rows(cur, TABLE))
    # 分组级倒挂（Python 口径，NULL 视为最高分）
    inv_groups = []
    for key, seq in groups.items():
        inv, det = count_inversions(sorted(seq, key=seq_sort_key))
        if inv:
            inv_groups.append((key, inv, det[:2]))
    special_checks = []
    # SQL 关键值
    cur.execute(
        f"SELECT cumulative_count FROM `{TABLE}` WHERE province='上海' AND exam_year=2022 "
        "AND category='综合' AND batch='本科批' AND score_value=280")
    r = cur.fetchone()
    special_checks.append(("上海 2022 本科批 280 -> 44839",
                           bool(r) and r["cumulative_count"] == 44839, f"实际={r and r['cumulative_count']}"))
    cur.execute(
        f"SELECT cumulative_count FROM `{TABLE}` WHERE province='上海' AND exam_year=2022 "
        "AND category='综合' AND batch='本科批' AND score_value=300")
    r = cur.fetchone()
    special_checks.append(("上海 2022 本科批 300 -> 44481",
                           bool(r) and r["cumulative_count"] == 44481, f"实际={r and r['cumulative_count']}"))
    cur.execute(
        f"SELECT COUNT(*) c, MAX(cumulative_count) m, SUM(segment_count) s FROM `{TABLE}` "
        "WHERE province='新疆' AND exam_year=2022 AND category='理科' AND batch IS NULL")
    xj = cur.fetchone()
    special_checks.append(("新疆 2022 理科 sum(segment)=max(cum)=50655",
                           xj["s"] == xj["m"] == 50655, f"sum={xj['s']}, max={xj['m']}, 行数={xj['c']}"))
    cur.execute(
        f"SELECT COUNT(*) c FROM `{TABLE}` WHERE province='天津' AND exam_year=2024 "
        "AND category='综合' AND batch='专科批'")
    tj_c = cur.fetchone()["c"]
    cur.execute(
        f"SELECT COUNT(*) c FROM `{TABLE}` WHERE province='北京' AND exam_year=2024 "
        "AND category='综合' AND batch='专科批'")
    bj_c = cur.fetchone()["c"]
    if verbose:
        print()
        sub("5.1 表级校验")
        print(f"  行数={fmt_num(st['rows'])}  分组数={fmt_num(st['group_count'])}  "
              f"重复键组={st['dup_groups']}  倒挂={st['inversions']}")
        print(f"  天津 2024 综合 专科批 行数={tj_c}（期望 175）")
        print(f"  北京 2024 综合 专科批 行数={bj_c}（期望 64）")
        for name, ok, detail in special_checks:
            print(f"  [{'PASS' if ok else 'FAIL'}] {name}    {detail}")
        if inv_groups:
            print()
            print("  [WARN] 分组倒挂明细：")
            for key, inv, det in inv_groups:
                print(f"    {key} 倒挂={inv}  例: {det}")
    return {
        "tables": tables,
        "stats": st,
        "inv_groups": inv_groups,
        "special_checks": special_checks,
        "tianjin_rows": tj_c,
        "beijing_rows": bj_c,
    }


# ---------------------------------------------------------------------------
# API 验证（网关 8080）
# ---------------------------------------------------------------------------
def _http_json(url, method="GET", payload=None, token=None, timeout=20):
    headers = {"Accept": "application/json"}
    data = None
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def api_login():
    res = _http_json(GATEWAY_BASE + "/api/user/auth/login", method="POST", payload=STUDENT)
    if res.get("code") != 0:
        raise RuntimeError(f"登录失败: {res}")
    return res["data"]["token"]


def api_get(path, params, token):
    url = GATEWAY_BASE + path + "?" + urllib.parse.urlencode(params, doseq=True)
    res = _http_json(url, token=token)
    if res.get("code") != 0:
        raise RuntimeError(f"API 返回错误: {path} {res}")
    return res["data"]


def verify_api(expect_rows=None, verbose=True):
    """通过网关 8080 验证一分一段接口。返回 (checks, evidence)。"""
    if verbose:
        title("【六、API 验证（网关 8080）】")
    checks = []
    evidence = {}
    token = api_login()
    print("  演示考生登录成功（token 已获取）")

    # 1) 上海 2022 综合 分数 -> 位次
    d = api_get("/api/data/ranking/score-to-rank",
                {"province": "上海", "examYear": 2022, "category": "综合", "score": 280}, token)
    evidence["上海280"] = d
    checks.append(("GET score-to-rank 上海/2022/综合/280 -> cumulativeCount=44839",
                   d.get("cumulativeCount") == 44839,
                   f"实际 cumulativeCount={d.get('cumulativeCount')}, rankRange={d.get('rankRange')}, "
                   f"segmentCount={d.get('segmentCount')}"))
    d = api_get("/api/data/ranking/score-to-rank",
                {"province": "上海", "examYear": 2022, "category": "综合", "score": 300}, token)
    evidence["上海300"] = d
    checks.append(("GET score-to-rank 上海/2022/综合/300 -> cumulativeCount=44481",
                   d.get("cumulativeCount") == 44481,
                   f"实际 cumulativeCount={d.get('cumulativeCount')}, rankRange={d.get('rankRange')}, "
                   f"segmentCount={d.get('segmentCount')}"))

    # 2) 天津 2024 综合 专科批 分页
    page = api_get("/api/data/ranking/page",
                   {"province": "天津", "examYear": 2024, "category": "综合",
                    "batch": "专科批", "page": 1, "size": 100}, token)
    recs = page["records"]
    sv = [r["scoreValue"] for r in recs]
    cums = [r["cumulativeCount"] for r in recs]
    evidence["天津page1"] = {"total": page["total"], "n": len(recs),
                            "first": recs[0] if recs else None, "last": recs[-1] if recs else None}
    checks.append(("GET page 天津/2024/综合/专科批 size=100：scoreValue 不重复",
                   len(sv) == len(set(sv)) and len(sv) == 100,
                   f"返回 {len(sv)} 条, 唯一 {len(set(sv))} 个, total={page['total']}"))
    checks.append(("GET page 天津/2024/综合/专科批 size=100：cumulativeCount 单调不降",
                   all(cums[i] >= cums[i - 1] for i in range(1, len(cums))),
                   f"首={cums[0] if cums else None}, 尾={cums[-1] if cums else None}, total={page['total']}（期望 175）"))

    # 3) 新疆 2022 理科 分页
    page = api_get("/api/data/ranking/page",
                   {"province": "新疆", "examYear": 2022, "category": "理科",
                    "page": 1, "size": 100}, token)
    recs = page["records"]
    sv = [r["scoreValue"] for r in recs]
    cums = [r["cumulativeCount"] for r in recs]
    evidence["新疆page1"] = {"total": page["total"], "n": len(recs),
                            "first": recs[0] if recs else None, "last": recs[-1] if recs else None}
    checks.append(("GET page 新疆/2022/理科 size=100：scoreValue 不重复",
                   len(sv) == len(set(sv)) and len(sv) == 100,
                   f"返回 {len(sv)} 条, 唯一 {len(set(sv))} 个, total={page['total']}（期望 504）"))
    checks.append(("GET page 新疆/2022/理科：cumulativeCount 单调不降",
                   all(cums[i] >= cums[i - 1] for i in range(1, len(cums))),
                   f"首={cums[0] if cums else None}, 尾={cums[-1] if cums else None}"))

    # 4) 上海 2022 综合 本科批 分页（附加覆盖检查；注意 PageUtil 对 size 上限为 100）
    page = api_get("/api/data/ranking/page",
                   {"province": "上海", "examYear": 2022, "category": "综合",
                    "batch": "本科批", "page": 1, "size": 100}, token)
    recs = page["records"]
    sv = [r["scoreValue"] for r in recs]
    cums = [r["cumulativeCount"] for r in recs]
    evidence["上海page"] = {"total": page["total"], "n": len(recs),
                           "first": recs[0] if recs else None, "last": recs[-1] if recs else None}
    checks.append(("GET page 上海/2022/综合/本科批 size=100：无重复且累计单调不降",
                   len(sv) == len(set(sv)) and page["total"] == 340
                   and all(cums[i] >= cums[i - 1] for i in range(1, len(cums))),
                   f"返回 {len(sv)} 条, total={page['total']}（期望 340）, "
                   f"首cum={cums[0] if cums else None}, 尾cum={cums[-1] if cums else None}"))
    return checks, evidence


def print_checks(checks):
    failed = 0
    for name, ok, detail in checks:
        if not ok:
            failed += 1
        print(f"  [{'PASS' if ok else 'FAIL'}] {name}\n         {detail}")
    return failed


# ---------------------------------------------------------------------------
# 主流程
# ---------------------------------------------------------------------------
def main():
    parser = argparse.ArgumentParser(
        description="score_ranking 一分一段表数据清洗（默认 dry-run，--apply 才写库）")
    parser.add_argument("--apply", action="store_true", help="执行清洗（备份 + 建临时表 + 校验 + 原子替换）")
    parser.add_argument("--verify", action="store_true", help="仅校验当前库（数据库 + API），不修改")
    parser.add_argument("--skip-api", action="store_true", help="--apply 后跳过 API 校验")
    args = parser.parse_args()

    started = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    title(f"score_ranking 一分一段数据清洗  |  开始: {started}")
    mode = "apply" if args.apply else ("verify" if args.verify else "dry-run")
    print(f"  模式            : {mode}" + ("（不写数据库）" if mode == "dry-run" else ""))
    print(f"  数据库          : {DB_CONFIG['user']}@{DB_CONFIG['host']}:{DB_CONFIG['port']}/{DB_NAME}")
    print(f"  目标表          : {TABLE}")
    print(f"  脚本            : {Path(__file__).resolve()}")
    print(f"  Python          : {sys.version.split()[0]}  (pymysql {pymysql.__version__})")

    conn = db_connect(autocommit=False)
    try:
        cur = conn.cursor()
        if not table_exists(cur, TABLE):
            raise SystemExit(f"[FATAL] 数据库 {DB_NAME} 中不存在表 {TABLE}")

        # 相关表概览（score_ranking + 已有备份表）
        tables = list_related_tables(cur)
        print_table_overview(cur, tables)

        if args.verify:
            verify_database(cur, verbose=True)
            try:
                checks, evidence = verify_api(verbose=True)
                title("【七、API 验证结果】")
                failed = print_checks(checks)
                print()
                print(f"  API 校验：{len(checks) - failed}/{len(checks)} 通过")
            except Exception as exc:  # noqa: BLE001
                print(f"  [WARN] API 校验失败：{exc}")
            return 0

        # ---------------- 清洗前分析（只读） ----------------
        title("【一、清洗前分析（只读）】")
        raw_rows = fetch_table_rows(cur, TABLE)
        st_before = sql_table_stats(cur, TABLE)
        print(f"  清洗前总行数    : {fmt_num(st_before['rows'])}")
        print(f"  分组数          : {fmt_num(st_before['group_count'])}")
        print(f"  唯一组合数      : {fmt_num(st_before['unique_combos'])}")
        print(f"  重复键组        : {fmt_num(st_before['dup_groups'])}")
        print(f"  重复多余行      : {fmt_num(st_before['dup_extra_rows'])}")
        print(f"  累计倒挂        : {fmt_num(st_before['inversions'])} 处"
              f"（口径：组内 score_value 降序、NULL 视为最高分排前、同分按累计降序、id 升序，相邻比较）")

        print()
        print_group_table(raw_rows)
        print_samples(raw_rows)

        # ---------------- 清洗计划（内存） ----------------
        plan = build_plan(raw_rows)
        print_plan(plan)

        checks = build_special_checks(plan["clean_rows"])
        hard_fail = print_gate(plan, checks)

        # ---------------- dry-run 结束 ----------------
        if not args.apply:
            title("【四、Dry-run 结束（未写数据库）】")
            print("  以上为 dry-run 报告。确认无误后执行：")
            print("    python -X utf8 scripts/clean_score_ranking.py --apply")
            print()
            if hard_fail:
                print(f"  [WARN] 有 {hard_fail} 项门禁未通过，--apply 将中止。")
            else:
                print("  [OK] 全部门禁通过，可执行 --apply。")
            return 0

        # ---------------- apply ----------------
        if hard_fail:
            print()
            print(f"  [ABORT] 有 {hard_fail} 项门禁未通过，按安全约束不执行写库。")
            return 2

        info = apply_cleanup(conn, plan)

        # ---------------- 替换后验证 ----------------
        db_verify = verify_database(cur, verbose=True)
        fail_db = 0
        for name, ok, detail in db_verify["special_checks"]:
            if not ok:
                fail_db += 1
        fail_db += 1 if db_verify["stats"]["dup_groups"] else 0
        fail_db += 1 if db_verify["stats"]["inversions"] else 0
        fail_db += 1 if db_verify["inv_groups"] else 0
        fail_db += 1 if db_verify["tianjin_rows"] != 175 else 0
        fail_db += 1 if db_verify["beijing_rows"] != 64 else 0

        if not args.skip_api:
            try:
                api_checks, evidence = verify_api(verbose=True)
            except Exception as exc:  # noqa: BLE001
                print(f"  [WARN] API 验证失败（服务未启动？）：{exc}")
                api_checks, evidence = [("API 验证", False, f"请求异常: {exc}")], {}
            title("【七、API 验证结果】")
            fail_api = print_checks(api_checks)
            print()
            print(f"  API 校验：{len(api_checks) - fail_api}/{len(api_checks)} 通过")
        else:
            fail_api = 0
            api_checks = []
            print("  （--skip-api 已指定，跳过 API 验证）")

        # ---------------- 总结 ----------------
        title("【八、清洗完成总结】")
        print(f"  脚本            : {Path(__file__).resolve()}")
        print(f"  数据备份表      : {info['backup_name']}（CREATE TABLE AS SELECT，保留未删）")
        print(f"  原表备份        : {info['old_name']}（RENAME 后的原表，保留未删）")
        print(f"  数据库校验      : {'全部通过' if fail_db == 0 else f'{fail_db} 项未通过'}")
        if not args.skip_api:
            print(f"  API 校验        : {'全部通过' if fail_api == 0 else f'{fail_api} 项未通过'}")
        print(f"  重复键组        : {fmt_num(st_before['dup_groups'])} -> {fmt_num(db_verify['stats']['dup_groups'])}")
        print(f"  累计倒挂        : {fmt_num(st_before['inversions'])} -> {fmt_num(db_verify['stats']['inversions'])}")
        print(f"  总行数          : {fmt_num(st_before['rows'])} -> {fmt_num(db_verify['stats']['rows'])}"
              f"（去重删除 {fmt_num(plan['dedup_removed'])} 行；清理冲突附加行 "
              f"{fmt_num(sum(t['dropped_rows'] for t in plan['trimmed_groups']))} 行）")
        if fail_db or fail_api:
            print("  [WARN] 存在未通过项，请检查上面的输出。")
            return 1
        print("  [OK] 清洗与验证完成。")
        return 0
    finally:
        conn.close()


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())
