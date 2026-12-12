package com.linfan.gaokao.data.controller;

import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.common.PageUtil;
import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.data.dto.OptionVO;
import com.linfan.gaokao.data.service.ScoreService;
import com.linfan.gaokao.data.service.PublicQueryCache;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 录取数据检索接口（模块5）。
 */
@RestController
@RequestMapping("/api/data/score")
public class ScoreController {

    private final ScoreService scoreService;

    private final PublicQueryCache cache;

    public ScoreController(ScoreService scoreService, PublicQueryCache cache) {
        this.scoreService = scoreService;
        this.cache = cache;
    }

    /**
     * 录取数据统一检索。
     *
     * 支持组合条件：考生省份、年份、科类、批次、最低分区间、位次区间、
     * 院校关键字、专业关键字、选科要求、985/211，以及排序与分页。
     */
    @GetMapping("/page")
    public Result<PageResult<Map<String, Object>>> page(
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer examYear,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String batch,
            @RequestParam(required = false) Integer minScore,
            @RequestParam(required = false) Integer maxScore,
            @RequestParam(required = false) Integer minRank,
            @RequestParam(required = false) Integer maxRank,
            @RequestParam(required = false) String schoolKeyword,
            @RequestParam(required = false) String majorKeyword,
            @RequestParam(required = false) String subjectRequirement,
            @RequestParam(required = false) Integer is985,
            @RequestParam(required = false) Integer is211,
            @RequestParam(required = false, defaultValue = "scoreDesc") String sortBy,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        Supplier<PageResult<Map<String, Object>>> query = () -> scoreService.page(province, examYear,
                category, batch, minScore, maxScore, minRank, maxRank, schoolKeyword, majorKeyword,
                subjectRequirement, is985, is211, sortBy, PageUtil.page(page), PageUtil.size(size));
        return Result.ok(page > 2 || schoolKeyword != null || majorKeyword != null ? query.get()
                : cache.get("score-page", PublicQueryCache.PAGE, query,
                        province, examYear, category, batch, minScore, maxScore, minRank, maxRank,
                        subjectRequirement, is985, is211, sortBy, page, size));
    }

    /**
     * 录取检索筛选器选项。
     */
    @GetMapping("/filters")
    public Result<Map<String, List<OptionVO>>> filters(
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer examYear) {
        return Result.ok(cache.get("score-filters", PublicQueryCache.FILTERS,
                () -> scoreService.filterOptions(province, examYear), province, examYear));
    }
}
