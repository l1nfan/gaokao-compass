package com.linfan.gaokao.data.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.CategoryMapping;
import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.common.ScoreLimits;
import com.linfan.gaokao.data.dto.OptionVO;
import com.linfan.gaokao.data.mapper.ScoreRankingMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一分一段查询服务（模块5）。
 *
 * 提供：一分一段表分页、分数 -> 位次、位次 -> 分数双向换算、批次控制线查询。
 * 位次换算逻辑见 ScoreRankingMapper 中的 SQL 注释。
 */
@Service
public class RankingService {

    private final ScoreRankingMapper rankingMapper;

    public RankingService(ScoreRankingMapper rankingMapper) {
        this.rankingMapper = rankingMapper;
    }

    /**
     * 一分一段表分页查询。
     */
    public PageResult<Map<String, Object>> page(String province, Integer examYear, String category,
                                                String batch, long page, long size) {
        String p = requireText(province, "请选择考生省份");
        if (examYear == null) {
            throw new BizException("请选择高考年份");
        }
        String c = requireText(category, "请选择科类");
        String b = trim(batch);
        long offset = (page - 1) * size;
        List<Map<String, Object>> records = rankingMapper.selectRankingPage(p, examYear, c, b, offset, size);
        long total = rankingMapper.countRanking(p, examYear, c, b);
        return PageResult.of(total, page, size, records);
    }

    /**
     * 一分一段筛选器选项（科类/批次随省份、年份变化）。
     */
    public Map<String, List<OptionVO>> filterOptions(String province, Integer examYear) {
        String p = trim(province);
        Map<String, List<OptionVO>> options = new LinkedHashMap<>();
        options.put("provinces", toOptions(rankingMapper.selectProvinceOptions()));
        options.put("years", toOptions(rankingMapper.selectYearOptions()));
        options.put("categories", toOptions(rankingMapper.selectCategoryOptions(p, examYear)));
        options.put("batches", toOptions(rankingMapper.selectBatchOptions(p, examYear, null)));
        return options;
    }

    /**
     * 分数 -> 位次（含位次区间、本段人数、批次及批次控制线）。
     */
    public Map<String, Object> scoreToRank(String province, Integer examYear, String category, int score) {
        String p = requireText(province, "请选择考生省份");
        if (examYear == null) {
            throw new BizException("请选择高考年份");
        }
        String c = requireText(category, "请选择科类");
        ScoreLimits.validate(p, score);
        Map<String, Object> row = rankingMapper.selectScoreToRank(p, examYear, c, score);
        if (row == null) {
            // 新高考改革过渡省份：当前科类缺历史年份时，尝试旧科类（物理类↔理科、历史类↔文科）
            row = queryScoreToRankWithAlias(p, examYear, c, score);
        }
        if (row == null) {
            throw new BizException("未找到该分数对应的一分一段数据，请检查省份/年份/科类"
                    + "（西藏等少数省份暂未提供一分一段表）");
        }
        enrichRankRange(row);
        return row;
    }

    /**
     * 位次 -> 分数（返回该位次所在的分数段、本段人数、批次及批次控制线）。
     */
    public Map<String, Object> rankToScore(String province, Integer examYear, String category, int rank) {
        String p = requireText(province, "请选择考生省份");
        if (examYear == null) {
            throw new BizException("请选择高考年份");
        }
        String c = requireText(category, "请选择科类");
        if (rank < 1) {
            throw new BizException("位次不合法：应大于等于 1");
        }
        Map<String, Object> row = rankingMapper.selectRankToScore(p, examYear, c, rank);
        if (row == null) {
            row = queryRankToScoreWithAlias(p, examYear, c, rank);
        }
        if (row == null) {
            throw new BizException("未找到该位次对应的一分一段数据，请检查省份/年份/科类"
                    + "（西藏等少数省份暂未提供一分一段表）");
        }
        enrichRankRange(row);
        return row;
    }

    /**
     * 指定省份/年份/科类的各批次控制线。
     */
    public List<Map<String, Object>> controlLines(String province, Integer examYear, String category) {
        String p = requireText(province, "请选择考生省份");
        if (examYear == null) {
            throw new BizException("请选择高考年份");
        }
        String c = requireText(category, "请选择科类");
        List<Map<String, Object>> lines = rankingMapper.selectControlLines(p, examYear, c);
        if (lines.isEmpty() && canUseAlias(p, c)) {
            for (String alias : CategoryMapping.withAliases(c)) {
                if (alias.equals(c)) {
                    continue;
                }
                lines = rankingMapper.selectControlLines(p, examYear, alias);
                if (!lines.isEmpty()) {
                    lines.forEach(line -> {
                        line.put("mappedCategory", true);
                        line.put("note", "该年份按「" + alias + "」控制线近似映射");
                    });
                    break;
                }
            }
        }
        return lines;
    }

    /**
     * 仅当该省确实存在该科类数据时，才允许按旧科类回退（避免广东“理科”被映射成物理类）。
     */
    private boolean canUseAlias(String province, String category) {
        try {
            return rankingMapper.countAdmissionCategory(province, category) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 旧科类回退：分数 → 位次。
     */
    private Map<String, Object> queryScoreToRankWithAlias(String province, Integer examYear,
                                                          String category, int score) {
        if (!canUseAlias(province, category)) {
            return null;
        }
        for (String alias : CategoryMapping.withAliases(category)) {
            if (alias.equals(category)) {
                continue;
            }
            Map<String, Object> row = rankingMapper.selectScoreToRank(province, examYear, alias, score);
            if (row != null) {
                row.put("mappedCategory", true);
                row.put("mappedFromCategory", alias);
                row.put("note", "该年份按「" + alias + "」一分一段近似映射");
                return row;
            }
        }
        return null;
    }

    /**
     * 旧科类回退：位次 → 分数。
     */
    private Map<String, Object> queryRankToScoreWithAlias(String province, Integer examYear,
                                                          String category, int rank) {
        if (!canUseAlias(province, category)) {
            return null;
        }
        for (String alias : CategoryMapping.withAliases(category)) {
            if (alias.equals(category)) {
                continue;
            }
            Map<String, Object> row = rankingMapper.selectRankToScore(province, examYear, alias, rank);
            if (row != null) {
                row.put("mappedCategory", true);
                row.put("mappedFromCategory", alias);
                row.put("note", "该年份按「" + alias + "」一分一段近似映射");
                return row;
            }
        }
        return null;
    }

    /**
     * 把 rankRange（如 "20-32"）解析成 rankStart/rankEnd，便于前端展示。
     */
    private void enrichRankRange(Map<String, Object> row) {
        Object range = row.get("rankRange");
        if (range == null) {
            return;
        }
        String s = String.valueOf(range).trim();
        String[] parts = s.split("-");
        try {
            if (parts.length == 2) {
                row.put("rankStart", Long.parseLong(parts[0].trim()));
                row.put("rankEnd", Long.parseLong(parts[1].trim()));
            } else if (parts.length == 1 && !parts[0].isEmpty()) {
                long v = Long.parseLong(parts[0].trim());
                row.put("rankStart", v);
                row.put("rankEnd", v);
            }
        } catch (NumberFormatException ignored) {
            // 区间格式异常时保持 null，不阻塞查询
        }
    }

    private String requireText(String value, String message) {
        if (!StringUtils.hasText(value)) {
            throw new BizException(message);
        }
        return value.trim();
    }

    private String trim(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private List<OptionVO> toOptions(List<Map<String, Object>> rows) {
        List<OptionVO> list = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object value = row.get("value");
            Object count = row.get("count");
            list.add(new OptionVO(value == null ? null : String.valueOf(value),
                    count == null ? null : ((Number) count).longValue()));
        }
        return list;
    }
}
