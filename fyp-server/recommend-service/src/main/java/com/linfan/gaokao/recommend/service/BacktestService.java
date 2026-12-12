package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.ScoreLimits;
import com.linfan.gaokao.recommend.mapper.ProbabilityDataMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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

    /** 代码只在本次回测目标年的同省同科类内使用，不能把它用作跨年标识。 */
    private record Code(String school, String schoolCode, String batch, String group, String majorCode) {
        static Code of(Map<String, Object> row) {
            String schoolCode = AdmissionCatalog.value(row, "schoolCode");
            String group = AdmissionCatalog.groupNumber(AdmissionCatalog.value(row, "majorGroup"));
            String majorCode = AdmissionCatalog.value(row, "majorCode");
            if (schoolCode.isEmpty() || group.isEmpty() || majorCode.isEmpty()) return null;
            return new Code(AdmissionCatalog.value(row, "schoolName"), schoolCode, AdmissionCatalog.value(row, "batch"),
                    group, majorCode);
        }
    }

    /** 某些录取公告把招生计划备注中的方向并入专业名。仅对完整吻合的唯一代码做对齐。 */
    private static Map<Code, AdmissionCatalog.Target> uniquePlans(AdmissionCatalog catalog,
                                                                  List<Map<String, Object>> actualRows) {
        Map<Code, AdmissionCatalog.Target> plans = new HashMap<>();
        if (!catalog.referenceOnly) {
            for (var target : catalog.targets()) {
                Code key = Code.of(target.row());
                if (key != null) {
                    if (plans.containsKey(key)) plans.put(key, null);
                    else plans.put(key, target);
                }
            }
            var seen = new HashSet<Code>();
            for (var row : actualRows) {
                var key = Code.of(row);
                if (key != null && !seen.add(key)) plans.remove(key);
            }
        }
        return plans;
    }

    private static boolean sameDirection(AdmissionCatalog.Target plan, AdmissionCatalog.Group actual) {
        if (plan == null || plan.group().equals(actual)
                || !plan.group().program().project().equals(actual.program().project())) return false;
        String clause = plan.text("majorNote").split("[;；]", 2)[0].trim();
        if (!(clause.startsWith("（") && clause.endsWith("）")
                || clause.startsWith("(") && clause.endsWith(")"))) return false;
        return actual.program().course().major().equals(plan.text("majorName") + clause);
    }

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
        var actualRows = dataMapper.selectYearTargets(province, List.of(category), targetYear);
        var plansByCode = uniquePlans(catalog, actualRows);
        int aligned = 0;
        int invalidActualRows = 0;
        Map<AdmissionCatalog.Group, Integer> actual = new HashMap<>();
        for (var row : actualRows) {
            Integer cutoff = AdmissionCatalog.number(row, "minRank");
            if (cutoff == null || cutoff < 1) {
                invalidActualRows++;
                continue;
            }
            var group = AdmissionCatalog.key(row);
            var plan = plansByCode.get(Code.of(row));
            if (sameDirection(plan, group)) {
                group = plan.group();
                aligned++;
            }
            actual.merge(group, cutoff, Math::max);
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

        var rankingRows = dataMapper.selectRankingRows(province, List.of(category), targetYear);
        var segments = segments(rankingRows, province);
        int maxRank = segments.stream().mapToInt(Segment::end).max().orElse(0);
        // 线上模型允许用历史控制线回退；对照实验需要目标年控制线，否则不能视为真实的线差估计。
        var calculator = new LineDiffCalculator(dataMapper);
        var lines = calculator.controlLineMap(province, category, targetYear, targetYear);
        var all = new ArrayList<BacktestMetrics.Sample>();
        var common = new ArrayList<BacktestMetrics.Sample>();
        var comparisonSchools = new HashSet<String>();
        int outOfRange = 0, invalidRank = 0, invalidCutoff = 0, missingRanking = 0, missingLine = 0;
        int coveredTargets = 0, olderBaselineTargets = 0;
        double cutoffApeSum = 0;
        var sampleFingerprint = new StringBuilder(province).append('|').append(category)
                .append('|').append(targetYear).append('|').append(java.util.Arrays.toString(RATIOS));
        var comparisonFingerprint = new StringBuilder(sampleFingerprint);
        for (var target : sampled) {
            var model = target.model();
            int actualRank = actual.get(target.group());
            int anchor = target.baselineRank();
            var line = calculator.find(lines, targetYear, target.group().program().batch());
            boolean validLine = line != null && line > 0 && line <= ScoreLimits.maxScoreFor(province);
            int previousSize = common.size();
            sampleFingerprint.append(target.group()).append('|').append(anchor).append('|').append(actualRank).append('\n');
            for (double ratio : RATIOS) {
                long candidateRank = Math.round(anchor * ratio);
                Integer score = scoreForRank(segments, candidateRank);
                var prediction = model.predict(candidateRank, score, settings);
                var sample = new BacktestMetrics.Sample(prediction, candidateRank <= actualRank, candidateRank <= anchor);
                all.add(sample);
                // 互斥计数。分段缺失或冲突时不使用下一分数段代替，线差缺失也不混入纯位次回退。
                if (maxRank == 0) missingRanking++;
                else if (actualRank > maxRank) invalidCutoff++;
                else if (candidateRank > maxRank) outOfRange++;
                else if (score == null) invalidRank++;
                else if (!validLine || prediction.line() == null) missingLine++;
                else {
                    common.add(sample);
                    comparisonFingerprint.append(target.group()).append('|').append(anchor).append('|')
                            .append(actualRank).append('|').append(candidateRank).append('|').append(score).append('\n');
                }
            }
            if (common.size() > previousSize) {
                coveredTargets++;
                comparisonSchools.add(target.text("schoolName"));
                if (model.year() != toYear) olderBaselineTargets++;
            }
            cutoffApeSum += Math.abs(model.rank() - actualRank) / (double) actualRank;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("province", province);
        result.put("category", category);
        result.put("targetYear", targetYear);
        result.put("historyYears", fromYear + "~" + toYear);
        result.put("totalTargetsWithHistory", candidates.size());
        result.put("sampledTargets", sampled.size());
        result.put("sampledSchools", sampled.stream().map(t -> t.text("schoolName")).distinct().count());
        result.put("alignedDirectionRows", aligned);
        result.put("invalidActualRows", invalidActualRows);
        result.put("planCoverage", catalog.coverage);
        result.put("candidatesPerTarget", RATIOS.length);
        result.put("totalPredictions", all.size());
        result.put("cutoffMape", BacktestMetrics.ratio(cutoffApeSum, sampled.size()));
        result.put("aggregationStrategy", aggregateStrategy);
        result.put("modelVersion", settings.modelVersion());
        result.put("dataVersion", settings.dataVersion());
        result.put("sampleId", fingerprint(sampleFingerprint));
        result.put("sampleAnchor", "MEDIAN");
        result.put("referenceOnly", catalog.referenceOnly);
        result.put("metrics", BacktestMetrics.evaluate(all, settings, false));
        result.put("metricsScope", "原始模拟口径。位次法、综合模型和基线包含全部模拟，线差法仅含可计算项。对照请使用 comparison。");

        var warnings = new ArrayList<String>();
        long positives = common.stream().filter(BacktestMetrics.Sample::label).count();
        if (common.isEmpty()) {
            warnings.add("没有共同有效样本，请核对目标年一分一段、控制线和历史线差，或切换回测范围。");
        } else {
            if (coveredTargets < BacktestMetrics.SMALL_SAMPLE || comparisonSchools.size() < 2) {
                warnings.add("共同样本不足 30 个目标或仅覆盖 1 所院校，指标可能波动较大。");
            }
            if (positives == 0 || positives == common.size()) {
                warnings.add("样本只含一种达线结果，无法计算 AUC。");
            }
        }
        if (catalog.referenceOnly) warnings.add("目标年缺少招生计划，使用历史项目作参考。");
        else if (!"COMPLETE".equals(catalog.coverage)) warnings.add("目标年招生计划覆盖有限或尚未核验。");
        if (catalog.historyMappingNote != null) warnings.add(catalog.historyMappingNote);

        Map<String, Object> comparison = new LinkedHashMap<>();
        comparison.put("size", common.size());
        comparison.put("coverage", BacktestMetrics.ratio(common.size(), all.size()));
        comparison.put("targets", coveredTargets);
        comparison.put("schools", comparisonSchools.size());
        comparison.put("positives", positives);
        comparison.put("olderBaselineTargets", olderBaselineTargets);
        comparison.put("maxRank", maxRank == 0 ? null : maxRank);
        comparison.put("excluded", Map.of("missingRanking", missingRanking, "invalidCutoff", invalidCutoff,
                "outOfRange", outOfRange, "invalidRank", invalidRank, "missingLine", missingLine));
        comparison.put("sampleId", common.isEmpty() ? null : fingerprint(comparisonFingerprint));
        comparison.put("warnings", warnings);
        comparison.put("metrics", BacktestMetrics.evaluate(common, settings, true));
        result.put("comparison", comparison);
        result.put("config", config(settings));
        result.put("note", "各策略使用同一组虚拟位次，以最近可比年份组内中位数为基准。仅验证是否达到目标年组内最低门槛，不能解释为真实个人录取率。"
                + ("COMPLETE".equals(catalog.coverage) ? "" : "目标年计划覆盖有限或尚未核验，样本结果不代表全省。"));
        return result;
    }

    private String fingerprint(StringBuilder value) {
        return org.springframework.util.DigestUtils.md5DigestAsHex(
                value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private record Segment(int start, int end, int score) {}

    private List<Segment> segments(List<Map<String, Object>> rows, String province) {
        var segments = new HashSet<Segment>();
        for (var row : rows) {
            Integer score = rankConverter.toInt(row.get("scoreValue"));
            Integer end = rankConverter.toInt(row.get("cumulativeCount"));
            Integer count = rankConverter.toInt(row.get("segmentCount"));
            if (score == null || score < 0 || score > ScoreLimits.maxScoreFor(province)
                    || end == null || count == null || count <= 0 || count > end) continue;
            segments.add(new Segment(end - count + 1, end, score));
        }
        return List.copyOf(segments);
    }

    private Integer scoreForRank(List<Segment> segments, long rank) {
        Integer score = null;
        for (var segment : segments) {
            if (rank < segment.start || rank > segment.end) continue;
            if (score != null && score != segment.score) return null;
            score = segment.score;
        }
        return score;
    }

    private Map<String, Object> config(ModelConfigService.Settings settings) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("weightRank", settings.weightRank());
        config.put("weightLine", settings.weightLine());
        config.put("thresholdBao", settings.thresholdBao());
        config.put("thresholdWen", settings.thresholdWen());
        config.put("yearDecay", ProbabilityModel.YEAR_DECAY);
        config.put("ratioRange", "0.7~1.3");
        config.put("ratios", RATIOS.clone());
        config.put("decisionThreshold", BacktestMetrics.DECISION_THRESHOLD);
        config.put("calibrationBins", BacktestMetrics.BIN_COUNT);
        config.put("smallSampleThreshold", BacktestMetrics.SMALL_SAMPLE);
        return config;
    }
}
