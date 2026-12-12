package com.linfan.gaokao.recommend.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/** 所有模型共用同一评价函数。先按原始概率累计，展示时才舍入。 */
final class BacktestMetrics {
    static final int BIN_COUNT = 10;
    static final int SMALL_SAMPLE = 30;
    static final double DECISION_THRESHOLD = 0.5;

    record Sample(CutoffModel.Prediction prediction, boolean label, boolean baseline) {}
    private record Point(double probability, boolean label) {}

    private BacktestMetrics() {}

    static Map<String, Object> evaluate(List<Sample> samples, ModelConfigService.Settings settings,
                                        boolean commonSample) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rank", score(samples, settings, CutoffModel.Prediction::rank));
        var withLine = commonSample ? samples : samples.stream().filter(s -> s.prediction.line() != null).toList();
        result.put("lineDiff", score(withLine, settings, CutoffModel.Prediction::line));
        result.put("combined", score(samples, settings, CutoffModel.Prediction::combined));
        result.put("baselineLastYear", baseline(samples));
        if (commonSample) {
            for (int share : List.of(25, 50, 75)) {
                var metrics = score(samples, settings,
                        p -> ProbabilityModel.combine(p.rank(), p.line(), share / 100.0, (100 - share) / 100.0));
                metrics.put("weightRank", share / 100.0);
                metrics.put("weightLine", (100 - share) / 100.0);
                result.put("fixed" + share, metrics);
            }
        }
        return result;
    }

    private static class Classification {
        private int tp, fp, tn, fn;

        void add(boolean predicted, boolean label) {
            if (predicted && label) tp++;
            else if (predicted) fp++;
            else if (label) fn++;
            else tn++;
        }

        Map<String, Object> metrics() {
            int n = tp + tn + fp + fn;
            Map<String, Object> metrics = new LinkedHashMap<>();
            metrics.put("size", n);
            metrics.put("tp", tp);
            metrics.put("fp", fp);
            metrics.put("tn", tn);
            metrics.put("fn", fn);
            metrics.put("correct", tp + tn);
            metrics.put("accuracy", ratio(tp + tn, n));
            metrics.put("precision", ratio(tp, tp + fp));
            metrics.put("recall", ratio(tp, tp + fn));
            metrics.put("f1", ratio(2 * tp, 2 * tp + fp + fn));
            return metrics;
        }
    }

    private static Map<String, Object> baseline(List<Sample> samples) {
        var classification = new Classification();
        for (var sample : samples) classification.add(sample.baseline, sample.label);
        var metrics = classification.metrics();
        metrics.put("hardClassifier", true);
        metrics.put("note", "最近可比年份组内位次中位数，仅预测达线或未达线。");
        return metrics;
    }

    private static class Bin {
        private int count, positives;
        private double sum;

        void add(double probability, boolean label) {
            count++;
            sum += probability;
            if (label) positives++;
        }

        Map<String, Object> summary() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("count", count);
            row.put("positives", positives);
            row.put("avgProbability", ratio(sum, count));
            row.put("cutoffPassRate", ratio(positives, count));
            row.put("gap", ratio(sum - positives, count));
            row.put("smallSample", count < SMALL_SAMPLE);
            return row;
        }
    }

    private static Map<String, Object> score(List<Sample> samples, ModelConfigService.Settings settings,
                                             ToDoubleFunction<CutoffModel.Prediction> predictor) {
        var classification = new Classification();
        var bins = new Bin[BIN_COUNT];
        for (int i = 0; i < bins.length; i++) bins[i] = new Bin();
        var buckets = new LinkedHashMap<String, Bin>();
        for (var name : List.of("冲", "稳", "保")) buckets.put(name, new Bin());
        var points = new ArrayList<Point>(samples.size());
        double brier = 0;
        for (var sample : samples) {
            double p = predictor.applyAsDouble(sample.prediction);
            double residual = p - (sample.label ? 1 : 0);
            brier += residual * residual;
            points.add(new Point(p, sample.label));
            classification.add(p >= DECISION_THRESHOLD, sample.label);
            bins[Math.min(bins.length - 1, (int) (p * bins.length))].add(p, sample.label);
            buckets.get(ProbabilityModel.bucket(p, settings.thresholdBao(), settings.thresholdWen())).add(p, sample.label);
        }
        var calibration = new ArrayList<Map<String, Object>>();
        double weightedGap = 0;
        for (int i = 0; i < bins.length; i++) {
            var bin = bins[i];
            if (bin.count == 0) continue;
            weightedGap += Math.abs(bin.sum - bin.positives);
            var row = bin.summary();
            row.put("index", i);
            row.put("range", String.format(Locale.ROOT, "%.1f-%.1f", i / (double) bins.length, (i + 1.0) / bins.length));
            calibration.add(row);
        }
        var bucketRows = new ArrayList<Map<String, Object>>();
        buckets.forEach((name, bin) -> {
            if (bin.count > 0) {
                var row = bin.summary();
                row.put("bucket", name);
                bucketRows.add(row);
            }
        });
        var metrics = classification.metrics();
        metrics.put("hardClassifier", false);
        metrics.put("auc", auc(points));
        metrics.put("brier", ratio(brier, samples.size()));
        metrics.put("ece", ratio(weightedGap, samples.size()));
        metrics.put("calibration", calibration);
        metrics.put("buckets", bucketRows);
        return metrics;
    }

    /** Mann-Whitney U。正负样本同分各计半次，只有一个类别时无法计算。 */
    private static Double auc(List<Point> points) {
        points.sort(Comparator.comparingDouble(Point::probability));
        int negatives = 0;
        double wins = 0;
        for (int i = 0; i < points.size();) {
            int j = i;
            int positiveTies = 0;
            while (j < points.size() && points.get(j).probability == points.get(i).probability) {
                if (points.get(j).label) positiveTies++;
                j++;
            }
            int negativeTies = j - i - positiveTies;
            wins += positiveTies * (negatives + negativeTies * 0.5);
            negatives += negativeTies;
            i = j;
        }
        return ratio(wins, negatives * (points.size() - negatives));
    }

    static Double ratio(double sum, int count) {
        return count == 0 ? null : Math.round(sum / count * 10000) / 10000.0;
    }
}
