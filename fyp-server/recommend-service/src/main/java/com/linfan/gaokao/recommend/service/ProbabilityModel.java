package com.linfan.gaokao.recommend.service;

import java.util.List;

/**
 * 录取门槛模型的数学函数。最新可比年份提供位次和线差基准，
 * 年份衰减权重用于估计历史波动，综合权重与分档阈值来自同一次评估的参数快照。
 */
public final class ProbabilityModel {

    /** 位次法权重 */
    public static final double WEIGHT_RANK = 0.6;
    /** 线差法权重 */
    public static final double WEIGHT_LINE = 0.4;
    /** 保底阈值 */
    public static final double THRESHOLD_BAO = 0.70;
    /** 稳妥阈值 */
    public static final double THRESHOLD_WEN = 0.35;
    /** 年份衰减系数：年龄每增加 1 年权重乘 0.6 */
    public static final double YEAR_DECAY = 0.6;

    private ProbabilityModel() {
    }

    /**
     * 历史门槛的加权统计量。
     */
    public static final class WeightedStats {
        private final double mean;
        private final double std;
        private final int n;

        public WeightedStats(double mean, double std, int n) {
            this.mean = mean;
            this.std = std;
            this.n = n;
        }

        public double getMean() {
            return mean;
        }

        public double getStd() {
            return std;
        }

        public int getN() {
            return n;
        }
    }

    /**
     * 按年份距目标年的距离做指数衰减加权，返回加权均值与加权标准差。
     *
     * @param values      历史值（与 years 一一对应）
     * @param years       历史年份
     * @param targetYear  目标年份（预测年）
     */
    public static WeightedStats weightedStats(List<Double> values, List<Integer> years, int targetYear) {
        int n = values.size();
        if (n == 0) {
            return new WeightedStats(Double.NaN, Double.NaN, 0);
        }
        double[] weights = new double[n];
        double sumW = 0;
        for (int i = 0; i < n; i++) {
            int age = Math.max(1, targetYear - years.get(i));
            weights[i] = Math.pow(YEAR_DECAY, age);
            sumW += weights[i];
        }
        double mean = 0;
        for (int i = 0; i < n; i++) {
            mean += weights[i] * values.get(i);
        }
        mean /= sumW;
        double var = 0;
        for (int i = 0; i < n; i++) {
            double d = values.get(i) - mean;
            var += weights[i] * d * d;
        }
        var /= sumW;
        return new WeightedStats(mean, Math.sqrt(var), n);
    }

    /**
     * 标准正态分布 CDF（Abramowitz-Stegun 7.1.26 近似，误差 < 1e-7）。
     */
    public static double normalCdf(double z) {
        double t = 1.0 / (1.0 + 0.2316419 * Math.abs(z));
        double d = 0.3989423 * Math.exp(-z * z / 2.0);
        double p = d * t * (0.3193815 + t * (-0.3565638 + t * (1.781478 + t * (-1.821256 + t * 1.330274))));
        return z > 0 ? 1.0 - p : p;
    }

    /**
     * 位次法概率：预测门槛位次 rankPred 附近服从正态分布，考生位次 rank 越靠前概率越高。
     */
    public static double rankProbability(long candidateRank, double predictedRank, double sigmaRank) {
        return clamp01(normalCdf((predictedRank - candidateRank) / sigmaRank));
    }

    /**
     * 线差法概率：预测门槛分 cutoffPred 附近服从正态分布，考生分数越高概率越高。
     */
    public static double scoreProbability(double candidateScore, double predictedCutoff, double sigmaScore) {
        return clamp01(normalCdf((candidateScore - predictedCutoff) / sigmaScore));
    }

    /**
     * 综合概率：位次法与线差法加权（缺失时退化）。
     */
    public static double combine(Double pRank, Double pLine) {
        return combine(pRank, pLine, WEIGHT_RANK, WEIGHT_LINE);
    }

    /**
     * 可配置权重的综合概率（权重由 sys_config 提供，后台参数配置真正生效）。
     */
    public static double combine(Double pRank, Double pLine, double weightRank, double weightLine) {
        if (pRank == null && pLine == null) {
            return 0.0;
        }
        if (pRank == null) {
            return clamp01(pLine);
        }
        if (pLine == null) {
            return clamp01(pRank);
        }
        double sum = weightRank + weightLine;
        if (sum <= 0) {
            return clamp01((pRank + pLine) / 2.0);
        }
        return clamp01((weightRank * pRank + weightLine * pLine) / sum);
    }

    /**
     * 概率分档：冲 / 稳 / 保（默认阈值）。
     */
    public static String bucket(double probability) {
        return bucket(probability, THRESHOLD_BAO, THRESHOLD_WEN);
    }

    /**
     * 可配置阈值的冲稳保分档（阈值由 sys_config 提供）。
     */
    public static String bucket(double probability, double thresholdBao, double thresholdWen) {
        if (probability >= thresholdBao) {
            return "保";
        }
        if (probability >= thresholdWen) {
            return "稳";
        }
        return "冲";
    }

    /**
     * 位次预测标准差下限：样本少或历史完全一致时避免过度自信。
     *
     * @param stats         历史门槛统计量
     * @param relativeFloor 相对下限（如 0.05 表示不低于均值的 5%）
     * @param absoluteFloor 绝对下限（如 50 名）
     */
    public static double sigmaRankFloor(WeightedStats stats, double relativeFloor, double absoluteFloor) {
        double floor;
        if (stats.getN() <= 1) {
            floor = Math.max(stats.getMean() * 0.08, absoluteFloor);
        } else {
            floor = Math.max(stats.getMean() * relativeFloor, absoluteFloor);
        }
        return Math.max(stats.getStd(), floor);
    }

    /**
     * 线差预测标准差下限（单位：分）。
     */
    public static double sigmaScoreFloor(WeightedStats stats, double multipleYearFloor) {
        if (stats.getN() <= 1) {
            return Math.max(stats.getStd(), multipleYearFloor * 2);
        }
        return Math.max(stats.getStd(), multipleYearFloor);
    }

    public static double clamp01(double v) {
        if (v < 0) {
            return 0;
        }
        return Math.min(v, 1);
    }
}
