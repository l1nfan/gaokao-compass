package com.linfan.gaokao.recommend.controller;

import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import com.linfan.gaokao.recommend.service.RecommendationService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class ScoreSimulationController {
    private final RecommendationService recommendations;

    public ScoreSimulationController(RecommendationService recommendations) {
        this.recommendations = recommendations;
    }

    @PostMapping("/api/recommend/simulation")
    public Result<Map<String, Object>> simulate(@Valid @RequestBody RecommendRequest request,
                                               @RequestParam(defaultValue = "5") int step) {
        return Result.ok(recommendations.simulate(request, step));
    }
}
