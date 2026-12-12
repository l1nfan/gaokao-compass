package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.ItemRequest;
import com.linfan.gaokao.recommend.dto.PlanContext;
import com.linfan.gaokao.recommend.dto.PlanRequest;
import com.linfan.gaokao.recommend.dto.ProbabilityRequest;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import com.linfan.gaokao.recommend.entity.VolunteerItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringJUnitConfig
@Sql(scripts = {"/plan-fixture.sql", "/catalog-fixture.sql"}, config = @SqlConfig(encoding = "UTF-8"))
@SuppressWarnings("unchecked")
class AdmissionWorkflowTest {
    @Configuration
    @Import({VolunteerPlanServiceTest.Config.class, BacktestService.class})
    static class Config {}

    @Autowired VolunteerPlanService plans;
    @Autowired RecommendationService recommendations;
    @Autowired ProbabilityService probability;
    @Autowired BacktestService backtest;
    @Autowired LineDiffCalculator lines;

    @BeforeEach
    void login() {
        UserContext.set(new UserContext.LoginUser(1L, "STUDENT", "test"));
    }

    @AfterEach
    void logout() {
        UserContext.clear();
    }

    @Test
    void currentPlansExcludeMissingHistoryOnlyTargetsAndKeepNewProgramsPending() {
        var result = recommendations.recommend(new RecommendRequest());
        assertThat(result).containsEntry("planCoverage", "PARTIAL").containsEntry("referenceOnly", false)
                .containsEntry("candidatePool", 5).containsEntry("pendingCount", 1);
        var items = allItems(result);
        assertThat(items).hasSize(5).noneMatch(row -> "统计学".equals(row.get("majorName")));
        assertThat(items).filteredOn(row -> "新专业".equals(row.get("majorName"))).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("available", false).doesNotContainKey("probability"));
        assertThat(items).filteredOn(row -> "本科提前批".equals(row.get("batch"))).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("predictedRank", 17500).containsEntry("eligibility", "UNKNOWN"));
        assertThat(items).filteredOn(row -> "中外合作办学".equals(row.get("enrollType"))).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("predictedRank", 95000));
    }

    @Test
    void recommendationProbabilityPlanAndCopyKeepIdenticalGroupCutoffs() {
        var filters = new RecommendRequest();
        filters.setBatch("本科批");
        filters.setExcludeSpecial(true);
        filters.setMajorKeyword("数学");
        var rows = allItems(recommendations.recommend(filters));
        assertThat(rows).hasSize(2);
        var id = (long) plans.create(draft()).get("id");
        for (var row : rows) {
            String group = (String) row.get("majorGroup");
            var request = single(group);
            var score = probability.evaluate(request);
            assertThat(score).containsEntry("predictedRank", "（211）".equals(group) ? 30700 : 12000)
                    .containsEntry("probability", row.get("probability")).containsEntry("bucket", row.get("bucket"));
            var detail = plans.createItem(id, item(group));
            var items = (List<VolunteerItem>) detail.get("items");
            var saved = items.get(items.size() - 1);
            assertThat(saved.getPredictedRank()).isEqualTo(row.get("predictedRank"));
            assertThat(saved.getProbability().doubleValue()).isEqualTo(row.get("probability"));
        }
        var gradient = (Map<String, Object>) plans.assessment(id).get("gradient");
        assertThat(gradient).containsEntry("schoolCount", 1).containsEntry("maxSchoolSharePercent", 100.0);
        assertThat(plans.submit(id)).containsEntry("status", "CONFIRMED").containsEntry("dataVersion", "gd-v1");
        assertThatThrownBy(() -> plans.recompute(id)).isInstanceOf(BizException.class);
        var copy = plans.duplicate(id);
        assertThat(copy).containsEntry("status", "DRAFT").containsEntry("dataVersion", "gd-v1");
        assertThat(plans.compare(List.of(id, (long) copy.get("id")))).containsEntry("versionMismatch", false);
    }

    @Test
    void ambiguityAndUnknownGroupNeverBorrowEasiestCutoff() {
        assertThat(probability.evaluate(single(null))).containsEntry("available", false)
                .doesNotContainKey("probability");
        assertThat(probability.evaluate(single("999"))).containsEntry("available", false);
    }

    @Test
    void parentChoosesBoundChildAndCannotSwitchDraftIdentity() {
        UserContext.set(new UserContext.LoginUser(4L, "PARENT", "parent"));
        var filters = new RecommendRequest();
        assertThatThrownBy(() -> recommendations.recommend(filters)).isInstanceOf(BizException.class);
        filters.setStudentUserId(3L);
        assertThatThrownBy(() -> recommendations.recommend(filters)).isInstanceOf(BizException.class);
        filters.setStudentUserId(2L);
        var result = recommendations.recommend(filters);
        assertThat(allItems(result)).singleElement().satisfies(item -> assertThat(item).containsEntry("majorCode", "02"));
        assertThat((Map<String, Object>) result.get("candidate")).containsEntry("rank", 181001);
        filters.setUsePreferences(false);
        assertThat(allItems(recommendations.recommend(filters))).hasSize(3);
        var draft = draft();
        draft.setStudentUserId(2L);
        long id = (long) plans.create(draft).get("id");
        draft.setStudentUserId(1L);
        assertThatThrownBy(() -> plans.update(id, draft)).isInstanceOf(BizException.class);
    }

    @Test
    void conflictingSubjectsPreventConfirmationAndNeverReceiveProbability() {
        var draft = draft();
        draft.setSubjectChoice("物理+生物+地理");
        draft.setFirstItem(item("211"));
        var detail = plans.create(draft);
        var item = ((List<VolunteerItem>) detail.get("items")).get(0);
        assertThat(item.getEligibility()).isEqualTo("MISMATCH");
        assertThat(item.getProbability()).isNull();
        long id = (long) detail.get("id");
        assertThatThrownBy(() -> plans.submit(id)).isInstanceOf(BizException.class);
        var assessment = plans.assessment(id);
        assertThat((Map<String, Object>) assessment.get("probabilities"))
                .containsEntry("average", null).containsEntry("coveragePercent", 0.0)
                .doesNotContainKeys("atLeastOneAdmitted", "atLeastOneAdmittedPercent");
        assertThat(assessment).containsEntry("orderOk", null).containsEntry("riskLevel", "选科冲突");
    }

    @Test
    void atomicFirstItemAndContextChecksRollBackAndNeverLeaveEmptyDraft() {
        var draft = draft();
        draft.setFirstItem(new ItemRequest());
        assertThatThrownBy(() -> plans.create(draft)).isInstanceOf(BizException.class);
        assertThat(plans.list()).isEmpty();
        var id = (long) plans.create(draft()).get("id");
        var item = item("211");
        item.setExpectedPlan(new PlanContext("广东", 2026, "物理类", 500, 181001, null, "物理+化学+生物"));
        assertThatThrownBy(() -> plans.createItem(id, item)).isInstanceOf(BizException.class);
        assertThat((List<?>) plans.detail(id).get("items")).isEmpty();
    }

    @Test
    void allStrategiesUseSameSamplesAndConfiguredThresholds() {
        var easy = backtest.run("广东", "物理类", 2026, 20, "EASIEST");
        var hard = backtest.run("广东", "物理类", 2026, 20, "HARDEST");
        assertThat(hard).containsEntry("sampleId", easy.get("sampleId")).containsEntry("totalPredictions", 18);
        assertThat(hard.get("cutoffMape")).isNotEqualTo(easy.get("cutoffMape"));
        assertThat((Map<String, Object>) easy.get("config")).containsEntry("thresholdBao", 0.99);
        var metrics = (Map<String, Map<String, Object>>) easy.get("metrics");
        var buckets = (List<Map<String, Object>>) metrics.get("combined").get("buckets");
        assertThat(buckets).filteredOn(row -> "保".equals(row.get("bucket"))).singleElement()
                .satisfies(row -> assertThat((double) row.get("avgProbability")).isGreaterThanOrEqualTo(0.99));
    }

    @Test
    void minorityProgramsAndOldGroupNumbersAreNeverMixedWithOrdinaryTargets() {
        // 广东技术师范大学网络空间安全。历史明细只有资格备注，目标年计划有招生类型。
        var plans = List.of(gd(2025, "230", "民族班", "只招少数民族聚居区少数民族考生", 0),
                gd(2025, "204", "普通类", "创新实验班", 0),
                gd(2025, "211", "普通类", "广州校区", 0));
        var history = List.of(gd(2022, "207", "", "只招少数民族考生", 204114),
                gd(2023, "204", "", "创新实验班", 85016),
                gd(2024, "204", "", "创新实验班", 80379),
                gd(2024, "211", "", "广州校区", 94940),
                gd(2024, "233", "", "只招少数民族聚居区少数民族考生", 226990));
        var catalog = new AdmissionCatalog(plans, history, "COMPLETE", "物理类", "EASIEST", 2025, lines, Map.of());
        for (var target : catalog.targets()) {
            var result = probability.assess(target, target.eligibility("物理类", "物理+化学+生物", null),
                    new RankConverter.ScoreRank(600, 30000), catalog, probability.settings(), false);
            switch (target.group().group()) {
                case "230" -> {
                    assertThat(target.model().history()).hasSize(2);
                    assertThat(result).containsEntry("available", false).containsEntry("eligibility", "UNKNOWN")
                            .doesNotContainKeys("probability", "bucket");
                }
                case "204" -> assertThat(result).containsEntry("predictedRank", 80379);
                case "211" -> assertThat(result).containsEntry("available", false);
                default -> throw new AssertionError("未预期的组号");
            }
        }
    }

    private Map<String, Object> gd(int year, String group, String type, String note, int rank) {
        return Map.of("schoolName", "广东技术师范大学", "majorName", "网络空间安全", "batch", "本科批",
                "majorGroup", "（" + group + "）", "enrollType", type, "majorNote", note,
                "examYear", year, "minRank", rank, "minScore", 500, "category", "物理类");
    }

    @Test
    void incompleteCoverageIsNotBalanced() {
        var id = (long) plans.create(draft()).get("id");
        plans.createItem(id, item("211"));
        plans.createItem(id, item("212"));
        var missing = item("215");
        missing.setMajorName("新专业");
        plans.createItem(id, missing);
        var assessment = plans.assessment(id);
        assertThat(assessment).containsEntry("riskLevel", "评估不完整");
        assertThat((Map<String, Object>) assessment.get("probabilities"))
                .containsEntry("coveragePercent", 66.7).containsEntry("unevaluated", 1);
    }

    @Test
    void historicalFallbackIsExplicitAndNeverUsedForCompleteEmptyPlans() {
        var history = List.of(gd(2024, "204", "", "创新实验班", 80379),
                gd(2025, "204", "", "创新实验班", 77555));
        var historical = new AdmissionCatalog(List.of(), history, null, "物理类", "EASIEST", 2026, lines, Map.of());
        assertThat(historical.referenceOnly).isTrue();
        var target = historical.targets().get(0);
        assertThat(target.referenceOnly()).isTrue();
        assertThat(target.eligibility("物理类", "物理+化学+生物", null).status()).isEqualTo("UNKNOWN");
        var complete = new AdmissionCatalog(List.of(), history, "COMPLETE", "物理类", "EASIEST", 2026, lines, Map.of());
        assertThat(complete.referenceOnly).isFalse();
        assertThat(complete.targets()).isEmpty();
    }

    @Test
    void sameGroupDirectionsWithoutAnExplicitChoiceRemainMarkedAsAggregated() {
        var history = List.of(gd(2023, "206", "", "实验班", 30000),
                gd(2024, "207", "", "实验班", 34000));
        var plans = List.of(gd(2025, "211", "普通类", "实验班", 0),
                gd(2025, "211", "普通类", "普通方向", 0));
        var catalog = new AdmissionCatalog(plans, history, "COMPLETE", "物理类", "EASIEST", 2025, lines, Map.of());
        var query = single("211");
        query.setSchoolName("广东技术师范大学");
        query.setMajorName("网络空间安全");
        query.setExamYear(2025);
        var result = probability.evaluate(query, new RankConverter.ScoreRank(600, 30000), catalog, probability.settings());
        assertThat(result).containsEntry("predictedRank", 34000).containsEntry("eligibility", "UNKNOWN")
                .doesNotContainKey("majorNote");
        assertThat(result.get("historyScope").toString()).contains("近似", "未指定方向");
    }

    @Test
    void subjectRulesTreatPartialOrUnknownSyntaxAsUnverified() {
        var first = "首选物理，再选";
        assertThat(status("物理+地理+生物", first + "化学/生物(2选1)")).isEqualTo("MATCH");
        assertThat(status("物理+地理+生物", first + "化学、生物(2科必选)")).isEqualTo("MISMATCH");
        assertThat(status("物理+化学+生物", first + "化学、生物(2科必选)")).isEqualTo("MATCH");
        assertThat(status("物理+地理", first + "化学")).isEqualTo("UNKNOWN");
        assertThat(status("物理+地理+生物", first + "未知规则")).isEqualTo("UNKNOWN");
    }

    private String status(String choice, String rule) {
        return Eligibility.check("物理类", choice, rule, "普通类", null, false, false).status();
    }

    private List<Map<String, Object>> allItems(Map<String, Object> response) {
        var layers = (Map<String, Map<String, Object>>) response.get("layers");
        var result = new ArrayList<Map<String, Object>>();
        for (var layer : layers.values()) result.addAll((List<Map<String, Object>>) layer.get("items"));
        return result;
    }

    private ProbabilityRequest single(String group) {
        var request = new ProbabilityRequest();
        request.setExamYear(2026);
        request.setProvince("广东");
        request.setCategory("物理类");
        request.setRank(30000);
        request.setSchoolName("测试大学");
        request.setMajorName("数学");
        request.setBatch("本科批");
        request.setMajorGroup(group);
        request.setEnrollType("普通类");
        request.setSubjectChoice("物理+化学+生物");
        return request;
    }

    private ItemRequest item(String group) {
        var item = new ItemRequest();
        item.setSchoolName("测试大学");
        item.setMajorName("数学");
        item.setBatch("本科批");
        item.setMajorGroup(group);
        item.setEnrollType("普通类");
        return item;
    }

    private PlanRequest draft() {
        var request = new PlanRequest();
        request.setName("模拟志愿");
        request.setProvince("广东");
        request.setCategory("物理类");
        request.setSubjectChoice("物理+化学+生物");
        request.setExamYear(2026);
        request.setRankNo(30000);
        return request;
    }
}
