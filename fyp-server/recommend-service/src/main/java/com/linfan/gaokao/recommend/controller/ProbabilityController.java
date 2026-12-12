package com.linfan.gaokao.recommend.controller;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.ProbabilityRequest;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import com.linfan.gaokao.recommend.service.BacktestService;
import com.linfan.gaokao.recommend.service.ProbabilityService;
import com.linfan.gaokao.recommend.service.RankConverter;
import com.linfan.gaokao.recommend.service.RecommendationService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 概率评估内核接口（模块7 核心，供模块6/7/8/9 共用）。
 */
@RestController
@RequestMapping("/api/recommend")
public class ProbabilityController {

    private final ProbabilityService probabilityService;
    private final BacktestService backtestService;
    private final RankConverter rankConverter;
    private final RecommendationService recommendationService;

    public ProbabilityController(ProbabilityService probabilityService, BacktestService backtestService,
                                 RankConverter rankConverter, RecommendationService recommendationService) {
        this.probabilityService = probabilityService;
        this.backtestService = backtestService;
        this.rankConverter = rankConverter;
        this.recommendationService = recommendationService;
    }

    /**
     * 单个院校专业的录取概率评估 + 冲稳保分档。
     */
    @PostMapping("/probability")
    public Result<Map<String, Object>> probability(@Valid @RequestBody ProbabilityRequest request) {
        return Result.ok(probabilityService.evaluate(request));
    }

    /**
     * 位次 ↔ 同位分跨年换算。
     *
     * 示例：/api/recommend/rank/convert?province=广东&category=物理类&fromYear=2024&toYear=2025&score=600
     */
    @GetMapping("/rank/convert")
    public Result<Map<String, Object>> convert(@RequestParam String province,
                                               @RequestParam String category,
                                               @RequestParam Integer fromYear,
                                               @RequestParam Integer toYear,
                                               @RequestParam(required = false) Integer score,
                                               @RequestParam(required = false) Long rank) {
        return Result.ok(rankConverter.convert(province, category, fromYear, toYear, score, rank));
    }

    /**
     * 志愿智能推荐（模块8）：结合考生档案与偏好，输出冲/稳/保分层推荐清单。
     */
    @PostMapping("/recommendation")
    public Result<Map<String, Object>> recommendation(@Valid @RequestBody RecommendRequest request) {
        return Result.ok(recommendationService.recommend(request));
    }

    /**
     * 概率模型回测。comparison 在同一批有效模拟位次上比较各模型，顶层 metrics 保留原有各方法可用样本口径。
     *
     * 示例：/api/recommend/evaluate/backtest?province=广东&category=物理类&targetYear=2025&sampleSize=300
     */
    @GetMapping("/evaluate/backtest")
    public Result<Map<String, Object>> backtest(@RequestParam String province,
                                                @RequestParam String category,
                                                @RequestParam Integer targetYear,
                                                @RequestParam(required = false) Integer sampleSize,
                                                @RequestParam(required = false) String strategy) {
        // 回测属于计算密集型的管理/论文实验接口，不允许普通考生反复调用（防止资源滥用）
        if (!UserContext.isAdmin()) {
            throw new BizException("回测接口仅管理员可用");
        }
        return Result.ok(backtestService.run(province, category, targetYear, sampleSize, strategy));
    }
}
