package com.linfan.gaokao.recommend.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 2022–2023 的目标年只有 1 年可比记录，使用降级模型；2024 起仍要求 2 年。 */
class SingleYearFallbackTest {
    private final LineDiffCalculator calculator = new LineDiffCalculator(null);
    private final Map<String, Integer> lines = Map.of("2021|本科批", 448, "2022|本科批", 445, "2023|本科批", 439);

    @Test
    void usesOneComparableYearForYearsBeforeTheArchiveStarts() {
        var catalog = catalog(2023, false);
        assertThat(catalog.targets()).hasSize(1);
        var target = catalog.targets().get(0);
        assertThat(target.model()).isNotNull();
        assertThat(target.scope()).contains("1 年", "仅 1 年可比");
        assertThat(catalog.singleYearFallback).isTrue();

        var prediction = target.model().predict(28000, 610, ModelConfigService.Settings.defaults());
        assertThat(prediction.combined()).isGreaterThan(0.5);
        assertThat(prediction.bucket()).isIn("冲", "稳", "保");
    }

    @Test
    void keepsTheTwoYearRequirementFrom2024On() {
        var catalog = catalog(2024, false);
        assertThat(catalog.targets()).hasSize(1);
        assertThat(catalog.targets().get(0).model()).isNull();
        assertThat(catalog.singleYearFallback).isFalse();
    }

    @Test
    void twoComparableYearsUseTheNormalModel() {
        var catalog = catalog(2023, true);
        assertThat(catalog.targets().get(0).model()).isNotNull();
        assertThat(catalog.targets().get(0).scope()).doesNotContain("仅 1 年可比");
        assertThat(catalog.singleYearFallback).isFalse();
    }

    private AdmissionCatalog catalog(int examYear, boolean twoYears) {
        var plans = List.of(row("schoolName", "测试大学", "majorName", "数学", "batch", "本科批",
                "majorGroup", "（201）", "majorCode", "01", "enrollType", "普通类",
                "subjectRequirement", "首选物理，再选不限", "planCount", 10, "tuition", 5000));
        var scores = new ArrayList<Map<String, Object>>();
        scores.add(score(2022, 30000, 600));
        if (twoYears) scores.add(score(2021, 31000, 598));
        return new AdmissionCatalog(plans, scores, "COMPLETE", "物理类", "EASIEST", examYear,
                calculator, lines, AdmissionMappings.empty());
    }

    private static Map<String, Object> score(int year, int rank, int score) {
        return row("schoolName", "测试大学", "majorName", "数学", "category", "物理类", "batch", "本科批",
                "majorGroup", "（201）", "enrollType", "普通类", "examYear", year,
                "minRank", rank, "minScore", score);
    }

    private static Map<String, Object> row(Object... values) {
        var row = new LinkedHashMap<String, Object>();
        for (int i = 0; i < values.length; i += 2) {
            row.put(String.valueOf(values[i]), values[i + 1]);
        }
        return row;
    }
}
