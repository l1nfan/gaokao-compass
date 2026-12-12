package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.recommend.mapper.ConfigMapper;
import com.linfan.gaokao.recommend.mapper.ProbabilityDataMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringJUnitConfig(VolunteerPlanServiceTest.Config.class)
@Sql(scripts = {"/plan-fixture.sql", "/catalog-fixture.sql"}, config = @SqlConfig(encoding = "UTF-8"))
@SuppressWarnings("unchecked")
class BacktestCalibrationTest {
    @Autowired ProbabilityDataMapper mapper;
    @Autowired ConfigMapper config;
    @Autowired DataSource db;
    JdbcTemplate jdbc;

    @BeforeEach
    void rankingWithGapAndRepeatedBatch() {
        jdbc = new JdbcTemplate(db);
        jdbc.update("DELETE FROM score_ranking");
        jdbc.update("""
                INSERT INTO score_ranking VALUES
                  ('广东', 2025, '物理类', '本科批', 415, '620', 620, 1000, 31000, NULL),
                  ('广东', 2026, '物理类', '本科批', 425, '640', 640, 11000, 11000, NULL),
                  ('广东', 2026, '物理类', '专科批', 200, '640', 640, 11000, 11000, NULL),
                  ('广东', 2026, '物理类', '本科批', 425, '610', 610, 10501, 22500, NULL),
                  ('广东', 2026, '物理类', '本科批', 425, '600', 600, 0, 30000, NULL),
                  ('广东', 2026, '物理类', '本科批', 425, '500', 500, 41000, 40000, NULL),
                  ('广东', 2026, '物理类', '本科批', 425, '800', 800, 10000, 50000, NULL)
                """);
        jdbc.update("UPDATE major_admission_score SET min_rank = 20500 WHERE exam_year=2026 AND min_rank=32000");
    }

    private Map<String, Object> run(String strategy) {
        var ranks = new RankConverter(mapper);
        var model = new ProbabilityService(mapper, ranks, new LineDiffCalculator(mapper), new ModelConfigService(config));
        return new BacktestService(mapper, ranks, model).run("广东", "物理类", 2026, 300, strategy);
    }

    private Map<String, Object> comparison(String strategy) {
        var result = run(strategy);
        assertThat(result).containsEntry("totalPredictions", 18).containsEntry("sampledTargets", 2);
        return (Map<String, Object>) result.get("comparison");
    }

    @Test
    void exportSharesSampleKeysAndOmitsCalibrationForHardClassifier() {
        var comparison = new ArrayList<String>();
        var calibration = new ArrayList<String>();
        BacktestReportIT.appendExperiment(run("EASIEST"), comparison, calibration);
        assertThat(comparison).hasSize(7).allSatisfy(row -> assertThat(row.split("\t", -1)).hasSize(28));
        assertThat(calibration).isNotEmpty().noneMatch(row -> row.contains("baselineLastYear"))
                .allSatisfy(row -> assertThat(row.split("\t", -1)).hasSize(12));
    }

    @Test
    void onlyComparableRanksEnterEveryModelAndAllWeightExperiments() {
        var report = comparison("EASIEST");
        assertThat(report).containsEntry("size", 14).containsEntry("targets", 2)
                .containsEntry("maxRank", 22500).containsEntry("coverage", 0.7778);
        assertThat((Map<String, Integer>) report.get("excluded")).containsEntry("outOfRange", 3)
                .containsEntry("invalidRank", 1).containsEntry("missingLine", 0);
        assertThat((List<String>) report.get("warnings")).anyMatch(s -> s.contains("不足 30"));
        var metrics = (Map<String, Map<String, Object>>) report.get("metrics");
        assertThat(metrics).containsOnlyKeys("rank", "lineDiff", "combined", "baselineLastYear",
                "fixed25", "fixed50", "fixed75");
        for (var row : metrics.values()) {
            assertThat(row).containsEntry("size", 14);
            assertThat((int) row.get("tp") + (int) row.get("fn")).isEqualTo(((Number) report.get("positives")).intValue());
        }
        assertThat(metrics.get("fixed75")).containsEntry("weightRank", 0.75).containsEntry("weightLine", 0.25);
        assertThat(comparison("HARDEST")).containsEntry("sampleId", report.get("sampleId"));
        assertThat(comparison("MEDIAN")).containsEntry("sampleId", report.get("sampleId"));
        jdbc.update("UPDATE score_ranking SET score_value=625 WHERE exam_year=2026 AND score_value=610");
        assertThat(comparison("MEDIAN").get("sampleId")).isNotEqualTo(report.get("sampleId"));
    }

    @Test
    void missingHistoryOrTargetLineDoesNotBecomeARankOnlyComparison() {
        jdbc.update("UPDATE score_ranking SET control_line=NULL WHERE exam_year=2026");
        var report = comparison("MEDIAN");
        assertThat(report).containsEntry("size", 0).containsEntry("sampleId", null);
        assertThat((Map<String, Integer>) report.get("excluded")).containsEntry("missingLine", 14);
        assertThat((List<String>) report.get("warnings")).anyMatch(s -> s.contains("没有共同有效样本"));
        jdbc.update("UPDATE score_ranking SET control_line=425 WHERE exam_year=2026");
        jdbc.update("DELETE FROM score_ranking WHERE exam_year=2025");
        assertThat((Map<String, Integer>) comparison("MEDIAN").get("excluded")).containsEntry("missingLine", 14);
        jdbc.update("DELETE FROM score_ranking");
        assertThat((Map<String, Integer>) comparison("MEDIAN").get("excluded")).containsEntry("missingRanking", 18);
    }

    @Test
    void invalidThresholdsAndConflictingScoreSegmentsAreExcludedOnlyOnce() {
        jdbc.update("UPDATE major_admission_score SET min_rank = 32000 WHERE min_rank=20500");
        jdbc.update("INSERT INTO score_ranking VALUES ('广东', 2026, '物理类', '本科批', 425, '630', 630, 1, 12000, NULL)");
        var report = comparison("EASIEST");
        assertThat(report).containsEntry("size", 7);
        assertThat((Map<String, Integer>) report.get("excluded"))
                .containsEntry("invalidCutoff", 9).containsEntry("invalidRank", 2).containsEntry("outOfRange", 0);
        jdbc.update("UPDATE major_admission_score SET min_rank=0 WHERE min_rank=32000");
        assertThat(run("MEDIAN")).containsEntry("invalidActualRows", 1).containsEntry("sampledTargets", 1);
    }

    private static BacktestMetrics.Sample sample(double p, boolean label) {
        return new BacktestMetrics.Sample(new CutoffModel.Prediction(p, p, p, "稳"), label, p >= 0.5);
    }

    @Test
    void calibrationUsesExactBinBoundariesAndWeightsEachBinByItsCount() {
        var report = BacktestMetrics.evaluate(List.of(sample(0, false), sample(0.1, true),
                sample(0.1, false), sample(1, true)), ModelConfigService.Settings.defaults(), true);
        var metrics = (Map<String, Object>) report.get("combined");
        assertThat(metrics).containsEntry("brier", 0.205).containsEntry("ece", 0.2)
                .containsEntry("auc", 0.875).containsEntry("accuracy", 0.75);
        var bins = (List<Map<String, Object>>) metrics.get("calibration");
        assertThat(bins).extracting(row -> row.get("index")).containsExactly(0, 1, 9);
        assertThat(bins.get(1)).containsEntry("range", "0.1-0.2").containsEntry("count", 2)
                .containsEntry("avgProbability", 0.1).containsEntry("cutoffPassRate", 0.5).containsEntry("gap", -0.4);
        assertThat((Map<String, Object>) report.get("baselineLastYear"))
                .containsEntry("hardClassifier", true).containsEntry("correct", 3)
                .doesNotContainKeys("auc", "brier", "ece", "calibration", "buckets");
    }

    @Test
    void singleClassAndEmptySamplesDoNotFabricateMetrics() {
        var settings = ModelConfigService.Settings.defaults();
        var oneClass = BacktestMetrics.evaluate(List.of(sample(0.5, true)), settings, true);
        assertThat((Map<String, Object>) oneClass.get("combined")).containsEntry("auc", null)
                .containsEntry("tp", 1).containsEntry("accuracy", 1.0);
        var empty = BacktestMetrics.evaluate(List.of(), settings, true);
        assertThat((Map<String, Object>) empty.get("combined")).containsEntry("brier", null)
                .containsEntry("ece", null).containsEntry("accuracy", null).containsEntry("calibration", List.of());
    }
}
