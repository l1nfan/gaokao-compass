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
        var rows = cache.get("coverage", PublicQueryCache.ROWS, () -> jdbc.queryForList("""
                SELECT province, exam_year AS examYear, category, dataset, status, source_note AS sourceNote
                FROM dataset_coverage ORDER BY exam_year DESC, province, category, dataset
                """));
        return Result.ok(rows.stream()
                .filter(row -> !StringUtils.hasText(province) || province.trim().equals(row.get("province")))
                .filter(row -> examYear == null || examYear.equals(((Number) row.get("examYear")).intValue()))
                .filter(row -> !StringUtils.hasText(category) || category.trim().equals(row.get("category")))
                .toList());
    }
}
