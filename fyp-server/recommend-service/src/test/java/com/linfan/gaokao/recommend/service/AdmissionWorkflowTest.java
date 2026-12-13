package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.ItemRequest;
import com.linfan.gaokao.recommend.dto.PlanContext;
import com.linfan.gaokao.recommend.dto.PlanRequest;
import com.linfan.gaokao.recommend.dto.ProbabilityRequest;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import com.linfan.gaokao.recommend.entity.VolunteerItem;
import com.linfan.gaokao.recommend.mapper.ProbabilityDataMapper;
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
    @Autowired ProbabilityDataMapper dataMapper;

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
    void selectedSubjectsFilterPlansAndClearingThemDoesNotRestoreTheProfile() {
        var request = new RecommendRequest();
        request.setSubjectChoice("物理+生物+地理");
        var filtered = recommendations.recommend(request);
        assertThat(filtered).containsEntry("excludedBySubjects", 2);
        assertThat(allItems(filtered)).hasSize(3)
                .allMatch(row -> "首选物理，再选不限".equals(row.get("subjectRequirement")));

        request.setSubjectChoice("");
        var cleared = recommendations.recommend(request);
        assertThat((Map<String, Object>) cleared.get("candidate")).containsEntry("subjectChoice", "");
        assertThat(allItems(cleared)).hasSize(5)
                .filteredOn(row -> "首选物理，再选化学".equals(row.get("subjectRequirement")))
                .hasSize(2).allMatch(row -> "UNKNOWN".equals(row.get("eligibility")));
    }

    @Test
    void partialPlansKeepHistoricalResultsSeparateAndAllowHistoricalOnlySearch() {
        var result = recommendations.recommend(new RecommendRequest());
        var references = (Map<String, Object>) result.get("historicalReferences");
        assertThat(references).containsEntry("count", 1).containsEntry("matchedCount", 1);
        var rows = (List<Map<String, Object>>) references.get("items");
        assertThat(rows).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("majorName", "统计学").containsEntry("examYear", 2025)
                .containsEntry("referenceOnly", true).containsEntry("available", false)
                .containsEntry("minRank", 32000).doesNotContainKeys("bucket", "probability", "planCount"));
        var filters = new RecommendRequest();
        filters.setMajorKeyword("统计学");
        var onlyHistory = recommendations.recommend(filters);
        assertThat(onlyHistory).containsEntry("matchedCount", 0).containsEntry("historicalReferences", references);
        assertThat(allItems(onlyHistory)).isEmpty();
        var request = single(null);
        request.setMajorName("统计学");
        assertThat(probability.evaluate(request)).containsEntry("available", false).doesNotContainKey("probability");
    }

    @Test
    void verifiedCorrespondenceIsScopedByYearAndProjectAndNeedsAnActualRecord() {
        var rows = dataMapper.verifiedMappings("广东", "物理类", 2026);
        assertThat(rows).hasSize(1);
        assertThat(dataMapper.verifiedMappings("广东", "历史类", 2026)).isEmpty();
        assertThat(dataMapper.verifiedMappings("广东", "物理类", 2025)).isEmpty();
        var mappings = new AdmissionMappings(rows, List.of());
        var target = Map.<String, Object>of("schoolName", "新大学", "majorName", "网络安全", "batch", "本科批",
                "majorGroup", "（209）", "enrollType", "普通类");
        var prev = Map.<String, Object>of("schoolName", "旧大学", "majorName", "信息安全", "batch", "本科一批",
                "majorGroup", "（205）", "minScore", 530, "minRank", 33400, "examYear", 2024, "category", "物理类");
        var latest = Map.<String, Object>of("schoolName", "新大学", "majorName", "网络安全", "batch", "本科批",
                "majorGroup", "（209）", "minScore", 550, "minRank", 32200, "examYear", 2025, "category", "物理类");
        var partial = new AdmissionCatalog(List.of(target), List.of(prev, latest), "PARTIAL", "物理类",
                "EASIEST", 2026, lines, Map.of("2024|本科一批", 450, "2026|本科批", 410), mappings);
        var item = partial.targets().get(0);
        assertThat(item.model().predictedScore()).isEqualTo(490);
        assertThat(item.scope()).contains("跨年映射", "2024/2025");
        assertThat(partial.historicalReferences()).isEmpty();
        assertThat(item.row().get("mappedSources").toString()).contains("旧大学", "信息安全", "205 组");
        var wrongProject = new java.util.HashMap<>(prev);
        wrongProject.put("majorNote", "地方专项");
        var unavailable = new AdmissionCatalog(List.of(target), List.of(wrongProject, latest), "COMPLETE", "物理类",
                "EASIEST", 2026, lines, Map.of(), mappings);
        var pending = unavailable.targets().get(0);
        assertThat(pending.model()).isNull();
        assertThat(pending.row()).containsEntry("rankSamples", 1).containsEntry("baseMinRank", 32200);
        assertThat(unavailable.historicalReferences()).isEmpty();
        for (String conflict : List.of("historyGroup", "targetGroup")) {
            var alternate = new java.util.HashMap<>(rows.get(0));
            alternate.put(conflict, "215");
            var ambiguous = new AdmissionMappings(List.of(rows.get(0), alternate), List.of());
            var uncertain = new AdmissionCatalog(List.of(target), List.of(prev, latest), "COMPLETE", "物理类",
                    "EASIEST", 2026, lines, Map.of(), ambiguous).targets().get(0);
            assertThat(uncertain.model()).isNull();
            assertThat(uncertain.row()).containsEntry("rankSamples", 1).doesNotContainKey("mappedSources");
        }
    }

    @Test
    void ambiguousSchoolRenamesAndZeroPlansDoNotGenerateCandidates() {
        var old = gd(2024, "204", "", "", 31000);
        var plan = new java.util.HashMap<>(gd(2025, "204", "普通类", "", 0));
        plan.put("schoolName", "新校名");
        var alias = Map.<String, Object>of("previousName", old.get("schoolName"), "currentName", "新校名");
        var unique = new AdmissionMappings(List.of(), List.of(alias));
        var catalog = new AdmissionCatalog(List.of(plan), List.of(old), "UNKNOWN", "物理类", "EASIEST",
                2025, lines, Map.of(), unique);
        assertThat(catalog.targets().get(0).row()).containsEntry("rankSamples", 1);
        assertThat(catalog.historicalReferences()).isEmpty();
        var ambiguous = new AdmissionMappings(List.of(), List.of(alias, Map.of("previousName", "新校名")));
        catalog = new AdmissionCatalog(List.of(plan), List.of(old), "UNKNOWN", "物理类", "EASIEST",
                2025, lines, Map.of(), ambiguous);
        assertThat(catalog.targets().get(0).row()).containsEntry("rankSamples", 0);
        var duplicates = new AdmissionMappings(List.of(), List.of(alias, Map.of("previousName", old.get("schoolName"))));
        assertThat(duplicates.underPreviousName(AdmissionCatalog.key(plan).program())).isNull();
        plan.put("planCount", 0);
        plan.put("schoolName", old.get("schoolName"));
        catalog = new AdmissionCatalog(List.of(plan), List.of(old), "UNKNOWN", "物理类", "EASIEST",
                2025, lines, Map.of(), unique);
        assertThat(catalog.targets()).isEmpty();
        assertThat(catalog.historicalReferences()).isEmpty();
    }

    @Test
    void unverifiedArchiveDoesNotSuggestClosedMajorsWhenSchoolBatchHasPlans() {
        var plan = gd(2025, "204", "普通类", "", 0);
        var oldProgram = new java.util.HashMap<>(gd(2024, "203", "", "", 31000));
        oldProgram.put("majorName", "更名前专业");
        var otherSchool = new java.util.HashMap<>(oldProgram);
        otherSchool.put("schoolName", "另一所大学");
        var mixed = new AdmissionCatalog(List.of(plan), List.of(oldProgram, otherSchool), "UNKNOWN", "物理类",
                "MEDIAN", 2025, lines, Map.of());
        assertThat(mixed.historicalReferences()).containsExactly(otherSchool);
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
        // 已确认方案可以刷新评估，但仍不能修改志愿内容。
        assertThat(plans.recompute(id)).containsEntry("status", "CONFIRMED").containsEntry("dataVersion", "gd-v1");
        assertThatThrownBy(() -> plans.update(id, new PlanRequest())).isInstanceOf(BizException.class);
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
    void filingThresholdsRemainOutsideHistoryAndBacktestLabels() {
        assertThat(dataMapper.selectYearTargets("广东", List.of("物理类"), 2025))
                .isNotEmpty()
                .noneMatch(row -> AdmissionCatalog.value(row, "majorNote").contains("专业投档口径"))
                .anyMatch(row -> row.get("majorNote") == null);
        assertThat(dataMapper.selectYearTargets("广东", List.of("物理类"), 2026)).hasSize(2);
    }

    @Test
    @Sql(scripts = {"/plan-fixture.sql", "/catalog-fixture.sql", "/direction-fixture.sql"},
            config = @SqlConfig(encoding = "UTF-8"))
    void backtestAlignsDirectionOnlyByUniqueSameYearCodesWithoutRewritingNames() {
        var result = backtest.run("广东", "物理类", 2027, 50);
        assertThat(result).containsEntry("alignedDirectionRows", 1).containsEntry("sampledTargets", 1)
                .containsEntry("totalPredictions", 9).containsEntry("sampledSchools", 1L);
        assertThat(dataMapper.selectYearTargets("广东", List.of("物理类"), 2027))
                .anyMatch(row -> "数学（创新班）".equals(row.get("majorName")));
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
