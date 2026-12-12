package com.linfan.gaokao.data.controller;

import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.data.service.PublicQueryCache;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class CoverageController {
    private final JdbcTemplate jdbc;
    private final PublicQueryCache cache;

    public CoverageController(JdbcTemplate jdbc, PublicQueryCache cache) {
        this.jdbc = jdbc;
        this.cache = cache;
    }

    /** 同一省年科类的招生计划、投档、专业录取和一分一段可有不同发布进度。 */
    @GetMapping("/api/data/coverage")
    public Result<List<Map<String, Object>>> coverage(@RequestParam(required = false) String province,
                                                       @RequestParam(required = false) Integer examYear,
                                                       @RequestParam(required = false) String category) {
        var rows = cache.get("coverage-v2", PublicQueryCache.ROWS, () -> jdbc.queryForList("""
                SELECT c.province, c.exam_year AS examYear, c.category, c.dataset, c.status,
                       c.source_note AS sourceNote, r.min_score AS rankingMinScore
                FROM dataset_coverage c
                LEFT JOIN (
                    SELECT exam_year, province, category, MIN(score_value) AS min_score
                    FROM score_ranking
                    WHERE score_value IS NOT NULL AND cumulative_count IS NOT NULL
                    GROUP BY exam_year, province, category
                ) r ON c.dataset = 'ranking' AND c.province = r.province
                    AND c.exam_year = r.exam_year AND c.category = r.category
                ORDER BY c.exam_year DESC, c.province, c.category, c.dataset
                """));
        return Result.ok(rows.stream()
                .filter(row -> !StringUtils.hasText(province) || province.trim().equals(row.get("province")))
                .filter(row -> examYear == null || examYear.equals(((Number) row.get("examYear")).intValue()))
                .filter(row -> !StringUtils.hasText(category) || category.trim().equals(row.get("category")))
                .toList());
    }
}
