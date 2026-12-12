package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.recommend.mapper.ProbabilityDataMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 回测以目标年实际门槛构造达线标签，不能解释为个人录取结果验证。 */
@Service
public class BacktestService {

    private static final double[] RATIOS = {0.7, 0.8, 0.9, 0.95, 1.0, 1.05, 1.1, 1.2, 1.3};

    private final ProbabilityDataMapper dataMapper;
    private final RankConverter rankConverter;
    private final ProbabilityService probability;

    public BacktestService(ProbabilityDataMapper dataMapper, RankConverter rankConverter,
                           ProbabilityService probability) {
        this.dataMapper = dataMapper;
        this.rankConverter = rankConverter;
        this.probability = probability;
    }

    /**
     * 执行回测。
     *
     * @param targetYear 预测目标年份（如 2025）
     * @param sampleSize 抽样目标数（按院校专业排序后等距抽样），默认 300
     */
    public Map<String, Object> run(String province, String category, Integer targetYear, Integer sampleSize) {
        return run(province, category, targetYear, sampleSize, null);
    }

    /**
     * @param strategy 聚合策略 EASIEST/HARDEST/MEDIAN；为空时读取 sys_config
     */
    public Map<String, Object> run(String province, String category, Integer targetYear,
                                   Integer sampleSize, String strategy) {
        if (!StringUtils.hasText(province)) {
            throw new BizException("请选择考生省份");
        }
        if (!StringUtils.hasText(category)) {
            throw new BizException("请选择科类");
        }
        if (targetYear == null) {
            throw new BizException("请选择目标年份");
        }
        int size = sampleSize == null || sampleSize <= 0 ? 300 : Math.min(sampleSize, 500);
        int fromYear = targetYear - 3;
        int toYear = targetYear - 1;
        var current = probability.settings();
        String aggregateStrategy = TargetAggregator.normalize(strategy != null ? strategy : current.aggregateStrategy());
        var settings = new ModelConfigService.Settings(current.weightRank(), current.weightLine(), current.thresholdBao(),
                current.thresholdWen(), current.defaultLimit(), current.cacheTtlMs(), aggregateStrategy, current.dataVersion());
        var catalog = probability.catalog(province, targetYear, category, settings);
        // 实际门槛仅用作标签。与线上一致，只对已匹配的同批次、同项目、同组目标进行评估。
        Map<AdmissionCatalog.Group, Integer> actual = new HashMap<>();
        for (var row : dataMapper.selectYearTargets(province, List.of(category), targetYear)) {
            int cutoff = AdmissionCatalog.number(row, "minRank");
            if (cutoff > 0) actual.merge(AdmissionCatalog.key(row), cutoff, Math::max);
        }
        Map<AdmissionCatalog.Group, AdmissionCatalog.Target> unique = new LinkedHashMap<>();
        for (var target : catalog.targets()) {
            if (!Eligibility.restricted(target.group().program().project())
                    && target.model() != null && actual.containsKey(target.group())) {
                unique.putIfAbsent(target.group(), target);
            }
        }
        var candidates = new ArrayList<>(unique.values());
        // 不按策略选出的明细字段排序，以保证组内记录变化时抽样目标仍完全一致。
        candidates.sort(java.util.Comparator.comparing(t -> t.group().toString()));
        if (candidates.isEmpty()) {
            throw new BizException("目标年份没有足够的可比记录（需要同项目至少 2 年历史录取和目标年门槛）");
        }
        // 等距抽样覆盖整个排序区间。样本位次和基线都始终用最近可比年份的组内中位数。
        int count = Math.min(size, candidates.size());
        var sampled = new ArrayList<AdmissionCatalog.Target>();
        for (int i = 0; i < count; i++) {
            sampled.add(candidates.get((int) ((i + 0.5) * candidates.size() / count)));
        }

        // 目标年份一分一段（位次 -> 分数换算）
        List<Map<String, Object>> rankingRows = dataMapper.selectRankingRows(
                province, List.of(category), targetYear);
        int[] scoreValues = new int[rankingRows.size()];
        long[] cumulative = new long[rankingRows.size()];
        for (int i = 0; i < rankingRows.size(); i++) {
            scoreValues[i] = rankConverter.toInt(rankingRows.get(i).get("scoreValue")) == null
                    ? 0 : rankConverter.toInt(rankingRows.get(i).get("scoreValue"));
            Long c = toLong(rankingRows.get(i).get("cumulativeCount"));
            cumulative[i] = c == null ? 0 : c;
        }

        List<Double> pRankList = new ArrayList<>();
        List<Double> pLineList = new ArrayList<>();
        List<Boolean> pLineLabels = new ArrayList<>();
        List<Double> pCombinedList = new ArrayList<>();
        List<Boolean> labels = new ArrayList<>();
        List<Boolean> baselinePreds = new ArrayList<>();
        double cutoffApeSum = 0;
        int cutoffApeN = 0;

        var sampleFingerprint = new StringBuilder(province).append('|').append(category)
                .append('|').append(targetYear).append('|').append(java.util.Arrays.toString(RATIOS));
        for (var target : sampled) {
            var model = target.model();
            long actualRank = actual.get(target.group());
            int anchor = target.baselineRank();
            sampleFingerprint.append(target.group()).append('|').append(anchor).append('|').append(actualRank).append('\n');
            for (double ratio : RATIOS) {
                long candidateRank = Math.max(1, Math.round(anchor * ratio));
                boolean label = candidateRank <= actualRank;
                Integer score = scoreForRank(scoreValues, cumulative, candidateRank);
                var p = model.predict(candidateRank, score, settings);
                pRankList.add(p.rank());
                pCombinedList.add(p.combined());
                if (p.line() != null) {
                    pLineList.add(p.line());
                    pLineLabels.add(label);
                }
                labels.add(label);
                baselinePreds.add(candidateRank <= anchor);
            }
            cutoffApeSum += Math.abs(model.rank() - actualRank) / (double) actualRank;
            cutoffApeN++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("province", province);
        result.put("category", category);
        result.put("targetYear", targetYear);
        result.put("historyYears", fromYear + "~" + toYear);
        result.put("totalTargetsWithHistory", candidates.size());
        result.put("sampledTargets", sampled.size());
        result.put("candidatesPerTarget", RATIOS.length);
        result.put("totalPredictions", labels.size());
        result.put("cutoffMape", cutoffApeN == 0 ? null : Math.round(cutoffApeSum / cutoffApeN * 10000) / 10000.0);
        result.put("aggregationStrategy", aggregateStrategy);
        result.put("modelVersion", settings.modelVersion());
        result.put("dataVersion", settings.dataVersion());
        result.put("sampleId", org.springframework.util.DigestUtils.md5DigestAsHex(
                sampleFingerprint.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        result.put("sampleAnchor", "MEDIAN");
        result.put("referenceOnly", catalog.referenceOnly);

        // 指标
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("rank", evaluate(pRankList, labels, settings));
        metrics.put("lineDiff", evaluate(pLineList, pLineLabels, settings));
        metrics.put("combined", evaluate(pCombinedList, labels, settings));
        metrics.put("baselineLastYear", evaluateBoolean(baselinePreds, labels));
        result.put("metrics", metrics);
        result.put("config", config(settings));
        result.put("note", "各策略使用同一组虚拟位次，以最近可比年份组内中位数为基准。仅验证是否达到目标年组内最低门槛，不能解释为真实个人录取率。");
        return result;
    }

    /**
     * 某年份各方法在阈值 0.5 下的分类指标。
     */
    private Map<String, Object> evaluate(List<Double> probabilities, List<Boolean> labels, ModelConfigService.Settings settings) {
        int n = probabilities.size();
        Map<String, Object> metrics = new LinkedHashMap<>();
        if (n == 0) {
            metrics.put("size", 0);
            return metrics;
        }
        int tp = 0, fp = 0, tn = 0, fn = 0;
        double brier = 0;
        for (int i = 0; i < n; i++) {
            double p = probabilities.get(i);
            boolean pred = p >= 0.5;
            boolean label = Boolean.TRUE.equals(labels.get(i));
            if (pred && label) {
                tp++;
            } else if (pred) {
                fp++;
            } else if (label) {
                fn++;
            } else {
                tn++;
            }
            brier += Math.pow(p - (label ? 1 : 0), 2);
        }
        double accuracy = (double) (tp + tn) / n;
        double precision = tp + fp == 0 ? 0 : (double) tp / (tp + fp);
        double recall = tp + fn == 0 ? 0 : (double) tp / (tp + fn);
        double f1 = precision + recall == 0 ? 0 : 2 * precision * recall / (precision + recall);
        metrics.put("size", n);
        metrics.put("tp", tp);
        metrics.put("fp", fp);
        metrics.put("tn", tn);
        metrics.put("fn", fn);
        metrics.put("accuracy", round4(accuracy));
        metrics.put("precision", round4(precision));
        metrics.put("recall", round4(recall));
        metrics.put("f1", round4(f1));
        metrics.put("auc", round4(auc(probabilities, labels)));
        metrics.put("brier", round4(brier / n));
        metrics.put("calibration", calibration(probabilities, labels));
        metrics.put("buckets", bucketAnalysis(probabilities, labels, settings));
        return metrics;
    }

    /**
     * 冲/稳/保分档的模拟达线率（检验概率分档的业务含义）。
     */
    private List<Map<String, Object>> bucketAnalysis(List<Double> probabilities, List<Boolean> labels, ModelConfigService.Settings settings) {
        String[] order = {"冲", "稳", "保"};
        Map<String, int[]> stats = new LinkedHashMap<>();
        Map<String, Double> probSum = new HashMap<>();
        for (String bucket : order) {
            stats.put(bucket, new int[2]);
            probSum.put(bucket, 0.0);
        }
        for (int i = 0; i < probabilities.size(); i++) {
            double p = probabilities.get(i);
            String bucket = ProbabilityModel.bucket(p, settings.thresholdBao(), settings.thresholdWen());
            stats.get(bucket)[0]++;
            probSum.put(bucket, probSum.get(bucket) + p);
            if (Boolean.TRUE.equals(labels.get(i))) {
                stats.get(bucket)[1]++;
            }
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (String bucket : order) {
            int[] s = stats.get(bucket);
            if (s[0] == 0) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("bucket", bucket);
            row.put("count", s[0]);
            row.put("cutoffPassRate", round4((double) s[1] / s[0]));
            row.put("avgProbability", round4(probSum.get(bucket) / s[0]));
            list.add(row);
        }
        return list;
    }

    /**
     * 对“是否达线”的布尔预测算准确率（基线方法）。
     */
    private Map<String, Object> evaluateBoolean(List<Boolean> preds, List<Boolean> labels) {
        int n = preds.size();
        Map<String, Object> metrics = new LinkedHashMap<>();
        if (n == 0) {
            metrics.put("size", 0);
            return metrics;
        }
        int correct = 0;
        for (int i = 0; i < n; i++) {
            if (Boolean.TRUE.equals(preds.get(i)) == Boolean.TRUE.equals(labels.get(i))) {
                correct++;
            }
        }
        metrics.put("size", n);
        metrics.put("accuracy", round4((double) correct / n));
        metrics.put("note", "基线采用最近可比年份组内中位数");
        return metrics;
    }

    /**
     * 分档校准：每 0.1 概率区间内的模拟达线率。
     */
    private List<Map<String, Object>> calibration(List<Double> probabilities, List<Boolean> labels) {
        int bins = 10;
        int[] counts = new int[bins];
        int[] positives = new int[bins];
        double[] probSums = new double[bins];
        for (int i = 0; i < probabilities.size(); i++) {
            double p = probabilities.get(i);
            int bin = Math.min(bins - 1, (int) Math.floor(p * bins));
            counts[bin]++;
            probSums[bin] += p;
            if (Boolean.TRUE.equals(labels.get(i))) {
                positives[bin]++;
            }
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (int b = 0; b < bins; b++) {
            if (counts[b] == 0) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("range", String.format("%.1f-%.1f", b * 0.1, (b + 1) * 0.1));
            row.put("count", counts[b]);
            row.put("avgProbability", round4(probSums[b] / counts[b]));
            row.put("cutoffPassRate", round4((double) positives[b] / counts[b]));
            list.add(row);
        }
        return list;
    }

    /**
     * ROC AUC（Mann-Whitney U，概率相同取平均秩）。
     */
    private double auc(List<Double> probabilities, List<Boolean> labels) {
        int n = probabilities.size();
        List<int[]> order = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            order.add(new int[]{i});
        }
        order.sort((a, b) -> Double.compare(probabilities.get(a[0]), probabilities.get(b[0])));
        double[] ranks = new double[n];
        int i = 0;
        while (i < n) {
            int j = i;
            while (j + 1 < n && probabilities.get(order.get(j + 1)[0])
                    .equals(probabilities.get(order.get(i)[0]))) {
                j++;
            }
            double avgRank = (i + j) / 2.0 + 1;
            for (int k = i; k <= j; k++) {
                ranks[order.get(k)[0]] = avgRank;
            }
            i = j + 1;
        }
        double sumRankPos = 0;
        int nPos = 0;
        int nNeg = 0;
        for (int k = 0; k < n; k++) {
            if (Boolean.TRUE.equals(labels.get(k))) {
                sumRankPos += ranks[k];
                nPos++;
            } else {
                nNeg++;
            }
        }
        if (nPos == 0 || nNeg == 0) {
            return 0.5;
        }
        return (sumRankPos - nPos * (nPos + 1) / 2.0) / ((double) nPos * nNeg);
    }

    /**
     * 位次 -> 分数，使用目标年一分一段（按累计人数升序查找第一个 >= 位次的分数段）。
     */
    private Integer scoreForRank(int[] scoreValues, long[] cumulative, long rank) {
        for (int i = 0; i < cumulative.length; i++) {
            if (cumulative[i] >= rank) {
                return scoreValues[i];
            }
        }
        return null;
    }

    private Map<String, Object> config(ModelConfigService.Settings settings) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("weightRank", settings.weightRank());
        config.put("weightLine", settings.weightLine());
        config.put("thresholdBao", settings.thresholdBao());
        config.put("thresholdWen", settings.thresholdWen());
        config.put("yearDecay", ProbabilityModel.YEAR_DECAY);
        config.put("ratioRange", "0.7~1.3");
        return config;
    }

    private Long toLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.valueOf(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private double round4(double v) {
        return Math.round(v * 10000) / 10000.0;
    }
}
