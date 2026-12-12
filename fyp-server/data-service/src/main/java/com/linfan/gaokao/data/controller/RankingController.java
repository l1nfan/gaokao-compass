package com.linfan.gaokao.data.controller;

import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.common.PageUtil;
import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.data.dto.OptionVO;
import com.linfan.gaokao.data.service.RankingService;
import com.linfan.gaokao.data.service.PublicQueryCache;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 一分一段查询接口（模块5）。
 */
@RestController
@RequestMapping("/api/data/ranking")
public class RankingController {

    private final RankingService rankingService;

    private final PublicQueryCache cache;

    public RankingController(RankingService rankingService, PublicQueryCache cache) {
        this.rankingService = rankingService;
        this.cache = cache;
    }

    /**
     * 一分一段表分页查询。
     */
    @GetMapping("/page")
    public Result<PageResult<Map<String, Object>>> page(
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer examYear,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String batch,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        return Result.ok(rankingService.page(province, examYear, category, batch,
                PageUtil.page(page), PageUtil.size(size)));
    }

    /**
     * 筛选器选项。
     */
    @GetMapping("/options")
    public Result<Map<String, List<OptionVO>>> options(
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer examYear) {
        return Result.ok(cache.get("ranking-filters", PublicQueryCache.FILTERS,
                () -> rankingService.filterOptions(province, examYear), province, examYear));
    }

    /**
     * 分数 -> 位次。
     */
    @GetMapping("/score-to-rank")
    public Result<Map<String, Object>> scoreToRank(
            @RequestParam String province,
            @RequestParam Integer examYear,
            @RequestParam String category,
            @RequestParam int score) {
        return Result.ok(cache.get("score-to-rank", PublicQueryCache.ROW,
                () -> rankingService.scoreToRank(province, examYear, category, score),
                province, examYear, category, score));
    }

    /**
     * 位次 -> 分数。
     */
    @GetMapping("/rank-to-score")
    public Result<Map<String, Object>> rankToScore(
            @RequestParam String province,
            @RequestParam Integer examYear,
            @RequestParam String category,
            @RequestParam int rank) {
        return Result.ok(rankingService.rankToScore(province, examYear, category, rank));
    }

    /**
     * 批次控制线。
     */
    @GetMapping("/control-lines")
    public Result<List<Map<String, Object>>> controlLines(
            @RequestParam String province,
            @RequestParam Integer examYear,
            @RequestParam String category) {
        return Result.ok(cache.get("control-lines", PublicQueryCache.ROWS,
                () -> rankingService.controlLines(province, examYear, category), province, examYear, category));
    }
}
