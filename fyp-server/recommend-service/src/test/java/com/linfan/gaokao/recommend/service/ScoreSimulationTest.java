package com.linfan.gaokao.recommend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringJUnitConfig
@Sql(scripts = {"/plan-fixture.sql", "/catalog-fixture.sql"}, config = @SqlConfig(encoding = "UTF-8"))
@SuppressWarnings("unchecked")
class ScoreSimulationTest {
    @Configuration
    @Import(VolunteerPlanServiceTest.Config.class)
    static class Config {}

    @Autowired RecommendationService recommendations;
    @Autowired LineDiffCalculator calculator;

    @BeforeEach
    void login() { UserContext.set(new UserContext.LoginUser(1L, "STUDENT", "demo")); }

    @AfterEach
    void cleanup() { UserContext.clear(); }

    private Stream<Map<String, Object>> items(Map<String, Object> result) {
        var layers = (Map<String, Map<String, Object>>) result.get("layers");
        return layers.values().stream().flatMap(layer -> ((List<Map<String, Object>>) layer.get("items")).stream());
    }

    @Test
    void evidenceUsesOnlyPriorYearsAndActualEffectiveWeights() {
        var result = recommendations.recommend(new RecommendRequest());
        var json = new ObjectMapper().valueToTree(result);
        assertThat(json.findValues("evidence")).hasSize(4);
        var rows = items(result).toList();
        for (var item : rows) {
            if (!Boolean.TRUE.equals(item.get("available"))) {
                assertThat(item).containsKey("reason").doesNotContainKey("evidence");
                continue;
            }
            var evidence = (CutoffModel.Evidence) item.get("evidence");
            assertThat(evidence.history()).extracting(CutoffModel.History::examYear).containsExactly(2024, 2025);
            assertThat(evidence.history().get(1).minRank()).isEqualTo(item.get("predictedRank"));
            assertThat(evidence.thresholdBao()).isEqualTo(0.99);
            assertThat(evidence.thresholdWen()).isEqualTo(0.1);
            assertThat(evidence.weightRank()).isEqualTo(1);
            assertThat(evidence.weightLine()).isZero();
            assertThat(item.get("pRank")).isEqualTo(item.get("probability"));
        }
    }

    @Test
    void evidenceIdentifiesControlLineFallbackAndNormalizedWeights() {
        var rows = List.of(
            Map.<String, Object>of("examYear", 2024, "minRank", 30800, "minScore", 580, "batch", "本科批"),
            Map.<String, Object>of("examYear", 2025, "minRank", 30700, "minScore", 590, "batch", "本科批"));
        var settings = new ModelConfigService.Settings(.2, .6, .7, .35, 5, 1000, "MEDIAN", "v1");
        var fallback = CutoffModel.fit(rows, 2026, "本科批", calculator, Map.of("2024|本科批", 430));
        var evidence = fallback.evidence(true, settings);
        assertThat(evidence.lineSourceYear()).isEqualTo(2024);
        assertThat(evidence.controlLineYear()).isEqualTo(2024);
        assertThat(evidence.weightLine()).isCloseTo(.75, org.assertj.core.data.Offset.offset(1e-8));
        var model = CutoffModel.fit(rows, 2026, "本科批", calculator,
                Map.of("2025|本科批", 430, "2026|本科批", 420));
        assertThat(model.evidence(true, settings).controlLineYear()).isEqualTo(2026);
        assertThat(model.predictedScore()).isEqualTo(580);
        assertThat(model.evidence(false, settings).weightRank()).isEqualTo(1);
    }

    @Test
    void comparesFullPoolEvenWithOneVisibleItemPerLayerAndPreservesPreciseBaseRank() {
        var request = new RecommendRequest();
        request.setLimitPerLayer(1);
        var report = recommendations.simulate(request, 5);
        assertThat(report).containsEntry("baseScore", 600).containsEntry("assessedCount", 4)
                .containsEntry("pendingCount", 1).containsEntry("planCoverage", "PARTIAL");
        var points = (List<ScoreSimulation.Point>) report.get("points");
        var targets = (List<ScoreSimulation.Target>) report.get("targets");
        assertThat(targets).hasSizeLessThan(4);
        assertThat(points).hasSize(11);
        assertThat(points.get(5).rank()).isEqualTo(30000);
        assertThat(points.get(4).rank()).isEqualTo(181455);
        assertThat(points.get(6).rank()).isEqualTo(30891);
        for (var point : points) {
            assertThat(point.chong() + point.wen() + point.bao()).isEqualTo(4);
            var verify = new RecommendRequest();
            verify.setScore(point.score());
            if (point.score() == 600) verify.setRank(30000);
            var actual = items(recommendations.recommend(verify)).toList();
            for (int i = 0; i < targets.size(); i++) {
                var target = targets.get(i);
                var estimate = point.estimates().get(i);
                assertThat(actual).filteredOn(row -> target.majorCode().equals(row.get("majorCode"))).singleElement()
                        .satisfies(row -> assertThat(row).containsEntry("probabilityPercent", estimate.probabilityPercent())
                                .containsEntry("bucket", estimate.bucket()));
            }
        }
        assertThat(request.getScore()).isNull();
        assertThat(request.getRank()).isNull();
    }

    @Test
    void boundsScoresMarksGapsAndRejectsUnsupportedSteps() {
        var req = new RecommendRequest();
        req.setScore(745);
        var high = (List<ScoreSimulation.Point>) recommendations.simulate(req, 5).get("points");
        assertThat(high.get(high.size() - 1).score()).isEqualTo(750);
        req.setScore(500);
        var low = (List<ScoreSimulation.Point>) recommendations.simulate(req, 1).get("points");
        assertThat(low.get(4).rank()).isNull();
        assertThat(low.get(4).estimates()).isEmpty();
        assertThatThrownBy(() -> recommendations.simulate(req, 0)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> recommendations.simulate(req, 1000)).isInstanceOf(BizException.class);
    }

    @Test
    void acceptsOnlyAuthorizedStudentAndRespectsPreferencesAndUnavailableTargets() {
        var req = new RecommendRequest();
        UserContext.set(new UserContext.LoginUser(4L, "PARENT", "demo"));
        req.setStudentUserId(3L);
        assertThatThrownBy(() -> recommendations.simulate(req, 5)).hasMessageContaining("已绑定");
        req.setStudentUserId(2L);
        assertThat(recommendations.simulate(req, 5)).containsEntry("assessedCount", 1).containsEntry("baseScore", 500);
        req.setStudentUserId(1L);
        req.setMajorKeyword("新专业");
        assertThatThrownBy(() -> recommendations.simulate(req, 5)).hasMessageContaining("暂无可评估");
    }
}
