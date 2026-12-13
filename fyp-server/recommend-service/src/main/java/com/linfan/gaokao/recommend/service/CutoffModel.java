package com.linfan.gaokao.recommend.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 共享门槛模型。历史必须已按年度升序排列，每年只能有一条可比记录。 */
record CutoffModel(int rank, int year, int score, double sigmaRank, Integer lineDiff,
                   Integer predictedScore, Double sigmaScore, List<History> history,
                   Integer lineSourceYear, Integer controlLineYear) {
    record History(int examYear, int minRank, int minScore, String batch, String majorGroup,
                   Integer controlLine, Integer lineDiff) {}

    record Prediction(double rank, Double line, double combined, String bucket) {}

    record Evidence(List<History> history, double weightRank, double weightLine, double thresholdBao,
                    double thresholdWen, long rankSigma, Double scoreSigma, Integer lineSourceYear,
                    Integer controlLineYear, String strategy) {}

    Evidence evidence(boolean hasLine, ModelConfigService.Settings settings) {
        double total = settings.weightRank() + settings.weightLine();
        double lineWeight = hasLine && total > 0 ? settings.weightLine() / total : 0;
        return new Evidence(history, 1 - lineWeight, lineWeight, settings.thresholdBao(), settings.thresholdWen(),
                Math.round(sigmaRank), sigmaScore == null ? null : Math.round(sigmaScore * 10) / 10.0,
                lineSourceYear, controlLineYear, settings.aggregateStrategy());
    }

    static CutoffModel fit(List<Map<String, Object>> rows, int year, String targetBatch, LineDiffCalculator calculator,
                           Map<String, Integer> lines) {
        return fit(rows, year, targetBatch, calculator, lines, false);
    }

    /**
     * @param allowSingle 目标年早于历史数据起点时，允许用唯一年份做降级估计。
     *                    仅由 AdmissionCatalog 在缺少第二年可比记录的目标年启用。
     */
    static CutoffModel fit(List<Map<String, Object>> rows, int year, String targetBatch, LineDiffCalculator calculator,
                           Map<String, Integer> lines, boolean allowSingle) {
        if (rows.isEmpty() || (!allowSingle && rows.size() < 2)) return null;
        List<Double> ranks = new ArrayList<>();
        List<Integer> years = new ArrayList<>();
        List<Double> diffs = new ArrayList<>();
        List<Integer> diffYears = new ArrayList<>();
        List<History> details = new ArrayList<>();
        Integer latestDiff = null;
        Integer cutoff = null;
        Integer lineSourceYear = null;
        Integer controlLineYear = null;
        for (var row : rows) {
            int y = AdmissionCatalog.number(row, "examYear");
            int rank = AdmissionCatalog.number(row, "minRank");
            int score = AdmissionCatalog.number(row, "minScore");
            String batch = AdmissionCatalog.value(row, "batch");
            Integer control = calculator.find(lines, y, batch);
            Integer diff = control == null ? null : score - control;
            if (diff != null) {
                latestDiff = diff;
                diffs.add(diff.doubleValue());
                diffYears.add(y);
                Integer target = calculator.find(lines, year, targetBatch);
                lineSourceYear = y;
                controlLineYear = target == null ? y : year;
                // 目标年控制线缺失时，只用同一条历史线差对应的控制线。
                cutoff = (target == null ? control : target) + diff;
            }
            years.add(y);
            ranks.add((double) rank);
            details.add(new History(y, rank, score, batch, (String) row.get("majorGroup"), control, diff));
        }
        var last = rows.get(rows.size() - 1);
        return new CutoffModel(AdmissionCatalog.number(last, "minRank"), AdmissionCatalog.number(last, "examYear"),
                AdmissionCatalog.number(last, "minScore"),
                ProbabilityModel.sigmaRankFloor(ProbabilityModel.weightedStats(ranks, years, year), 0.05, 50),
                latestDiff, cutoff, diffs.isEmpty() ? null :
                ProbabilityModel.sigmaScoreFloor(ProbabilityModel.weightedStats(diffs, diffYears, year), 6.0),
                List.copyOf(details), lineSourceYear, controlLineYear);
    }

    Prediction predict(long candidateRank, Integer candidateScore, ModelConfigService.Settings settings) {
        double pRank = ProbabilityModel.rankProbability(candidateRank, rank, sigmaRank);
        Double pLine = candidateScore == null || predictedScore == null ? null
                : ProbabilityModel.scoreProbability(candidateScore, predictedScore, sigmaScore);
        double combined = ProbabilityModel.combine(pRank, pLine, settings.weightRank(), settings.weightLine());
        return new Prediction(pRank, pLine, combined,
                ProbabilityModel.bucket(combined, settings.thresholdBao(), settings.thresholdWen()));
    }

    void describe(Map<String, Object> result, Prediction p, boolean includeHistory) {
        result.put("available", true);
        result.put("baseYear", year);
        result.put("baseMinScore", score);
        result.put("baseMinRank", rank);
        result.put("predictedRank", rank);
        result.put("predictedCutoffScore", predictedScore);
        result.put("rankSamples", history.size());
        result.put("pRank", round3(p.rank));
        result.put("pLine", p.line == null ? null : round3(p.line));
        result.put("probability", round3(p.combined));
        result.put("probabilityPercent", Math.round(p.combined * 1000) / 10.0);
        result.put("bucket", p.bucket);
        if (includeHistory) {
            result.put("history", history);
            result.put("predictedRankSource", year);
            result.put("rankSigma", Math.round(sigmaRank));
            result.put("predictedLineDiff", lineDiff);
            result.put("scoreSigma", sigmaScore == null ? null : Math.round(sigmaScore * 10) / 10.0);
        }
    }

    private static double round3(double v) { return Math.round(v * 1000) / 1000.0; }
}
