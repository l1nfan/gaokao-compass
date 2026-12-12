package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.CategoryMapping;
import com.linfan.gaokao.common.ScoreLimits;
import com.linfan.gaokao.recommend.mapper.ProbabilityDataMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 位次 ↔ 同位分换算（模块7 的基础组件）。
 *
 * 换算方法：先把分数换算成当年位次，再在目标年份的一分一段表中按同一位次查到对应分数段，
 * 该分数段的分数即“同位分”。跨年比较时同时比较位次与同位分，避免不同年份试卷难度差异。
 */
@Service
public class RankConverter {

    private final ProbabilityDataMapper dataMapper;

    public RankConverter(ProbabilityDataMapper dataMapper) {
        this.dataMapper = dataMapper;
    }

    public record ScoreRank(Integer score, Integer rank) {}

    /**
     * 同分段内保留实际位次。分数与位次冲突时按分数重算，未公布一分一段时保留手动输入。
     */
    public ScoreRank resolve(String province, Integer year, String category, Integer score, Integer rank) {
        ScoreLimits.validate(province, score);
        if (rank != null && rank < 1) {
            throw new BizException("位次应大于等于 1");
        }
        if (year == null || !StringUtils.hasText(province) || !StringUtils.hasText(category)) {
            return new ScoreRank(score, rank);
        }
        if (score == null) {
            return new ScoreRank(rank == null ? null : scoreValueByRank(province, year, category, rank), rank);
        }
        for (String cat : CategoryMapping.withAliases(category)) {
            Map<String, Object> row = dataMapper.selectScoreToRank(province, year, cat, score);
            if (row == null) {
                continue;
            }
            Integer end = toInt(row.get("rankNo"));
            Integer count = toInt(row.get("segmentCount"));
            if (end == null) {
                continue;
            }
            boolean inRange = rank != null && count != null && rank <= end && rank > end - count;
            return new ScoreRank(score, inRange ? rank : end);
        }
        return new ScoreRank(score, rank);
    }

    public Integer rankByScore(String province, Integer examYear, String category, int score) {
        return resolve(province, examYear, category, score, null).rank();
    }

    BizException missingRank(String province, int year, String category, int score) {
        var coverage = dataMapper.selectRankingCoverage(province, year, CategoryMapping.withAliases(category));
        String scope = province + " " + year + " 年" + category;
        if (coverage.rowCount() == 0) {
            return new BizException(scope + "暂未收录一分一段表，请核对科类或填写实际位次");
        }
        if (coverage.minScore() != null && score < coverage.minScore()) {
            return new BizException(scope + "一分一段表最低收录 " + coverage.minScore()
                    + " 分，您填写的 " + score + " 分低于此范围，请填写实际位次");
        }
        return new BizException(scope + "一分一段表中 " + score + " 分对应的位次数据不完整，请填写实际位次");
    }

    /**
     * 位次 -> 分数段（返回 scoreValue / score 区间 / 位次区间）。
     */
    public Map<String, Object> scoreByRank(String province, Integer examYear, String category, long rank) {
        for (String cat : CategoryMapping.withAliases(category)) {
            Map<String, Object> row = dataMapper.selectRankToScore(province, examYear, cat, rank);
            if (row != null) {
                if (!cat.equals(category)) {
                    row.put("mappedCategory", true);
                    row.put("mappedFromCategory", cat);
                    row.put("note", "该年份按「" + cat + "」一分一段近似映射");
                }
                return row;
            }
        }
        return null;
    }

    /**
     * 位次 -> 分数（仅返回数值）。
     */
    public Integer scoreValueByRank(String province, Integer examYear, String category, long rank) {
        Map<String, Object> row = scoreByRank(province, examYear, category, rank);
        return row == null ? null : toInt(row.get("scoreValue"));
    }

    /**
     * 跨年同位分换算：给定 fromYear 的分数或位次，换算到 toYear 的同位分。
     *
     * @param fromYear 来源年份
     * @param toYear   目标年份
     * @param score    来源年份的分数（与 rank 二选一，优先 rank）
     * @param rank     来源年份的位次
     */
    public Map<String, Object> convert(String province, String category, Integer fromYear, Integer toYear,
                                       Integer score, Long rank) {
        if (!StringUtils.hasText(province)) {
            throw new BizException("请选择考生省份");
        }
        if (!StringUtils.hasText(category)) {
            throw new BizException("请选择科类");
        }
        if (fromYear == null || toYear == null) {
            throw new BizException("请提供来源年份与目标年份");
        }
        Long sourceRank = rank;
        if (sourceRank == null) {
            if (score == null) {
                throw new BizException("请提供分数或位次");
            }
            Integer r = rankByScore(province.trim(), fromYear, category.trim(), score);
            if (r == null) {
                throw new BizException("未找到该分数在 " + fromYear + " 年的一分一段数据");
            }
            sourceRank = r.longValue();
        }
        Map<String, Object> target = scoreByRank(province.trim(), toYear, category.trim(), sourceRank);
        if (target == null) {
            throw new BizException("未找到该位次在 " + toYear + " 年的一分一段数据");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("province", province.trim());
        result.put("category", category.trim());
        result.put("fromYear", fromYear);
        result.put("toYear", toYear);
        result.put("rank", sourceRank);
        result.put("equivalentScore", toInt(target.get("scoreValue")));
        result.put("scoreBand", target.get("score"));
        result.put("rankRange", target.get("rankRange"));
        result.put("batch", target.get("batch"));
        if (Boolean.TRUE.equals(target.get("mappedCategory"))) {
            result.put("mappedCategory", true);
            result.put("mappedFromCategory", target.get("mappedFromCategory"));
            result.put("note", "同位分 = 目标年份中与来源年份位次相同/最接近的分数段（改革过渡省份按旧科类近似映射）");
        } else {
            result.put("note", "同位分 = 目标年份中与来源年份位次相同/最接近的分数段");
        }
        return result;
    }

    public Integer toInt(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
