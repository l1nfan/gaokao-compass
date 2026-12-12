package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.ScoreLimits;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 一次筛选后共用同一份模型快照。每个分值只做一次位次换算，不重新构建候选池。 */
final class ScoreSimulation {
    private ScoreSimulation() {}

    record Estimate(String bucket, double probabilityPercent) {}
    record Point(int score, Integer rank, int chong, int wen, int bao, List<Estimate> estimates) {}
    record Target(String schoolName, String majorName, String batch, String majorGroup,
                  String majorCode, String majorNote, String enrollType) {
        static Target of(Map<String, Object> row) {
            return new Target(text(row, "schoolName"), text(row, "majorName"), text(row, "batch"),
                    text(row, "majorGroup"), text(row, "majorCode"), text(row, "majorNote"), text(row, "enrollType"));
        }
        private static String text(Map<String, Object> row, String field) {
            return AdmissionCatalog.value(row, field);
        }
    }

    static Map<String, Object> compare(String province, int year, String category,
            RankConverter.ScoreRank base, int step, RankConverter converter, ModelConfigService.Settings settings,
            AdmissionCatalog catalog, Map<Map<String, Object>, CutoffModel> models,
            List<Map<String, Object>> visible, int pending) {
        if (base.score() == null) throw new BizException("当前位次无法换算为分数，请补充分数后再模拟");
        if (models.isEmpty()) throw new BizException("暂无可评估的专业，请调整筛选条件");
        List<Point> points = new ArrayList<>();
        int maxScore = ScoreLimits.maxScoreFor(province);
        // 每侧最多五个点。中心点使用实际同分位次，其他点按推荐接口同一规则处理。
        for (int offset = -5; offset <= 5; offset++) {
            int score = base.score() + offset * step;
            if (score < 0 || score > maxScore) continue;
            Integer rank = offset == 0 ? base.rank() : converter.rankByScore(province, year, category, score);
            if (rank == null || rank < 1) {
                points.add(new Point(score, null, 0, 0, 0, List.of()));
                continue;
            }
            int chong = 0, wen = 0, bao = 0;
            // 数量涵盖所有符合条件的可评估项目，与每档展示上限无关。
            for (var model : models.values()) {
                switch (model.predict(rank, score, settings).bucket()) {
                    case "冲" -> chong++;
                    case "稳" -> wen++;
                    case "保" -> bao++;
                }
            }
            // 每一行沿用基准分数的同一组项目顺序，以便逐项比较分档变化。
            var estimates = visible.stream().map(item -> {
                var p = models.get(item).predict(rank, score, settings);
                return new Estimate(p.bucket(), Math.round(p.combined() * 1000) / 10.0);
            }).toList();
            points.add(new Point(score, rank, chong, wen, bao, estimates));
        }
        return Map.of("baseScore", base.score(), "points", points, "targets", visible.stream().map(Target::of).toList(),
                "assessedCount", models.size(), "pendingCount", pending, "referenceOnly", catalog.referenceOnly,
                "planCoverage", catalog.coverage, "modelVersion", settings.modelVersion(), "dataVersion", settings.dataVersion(),
                "thresholds", Map.of("thresholdWen", settings.thresholdWen(), "thresholdBao", settings.thresholdBao()));
    }
}
