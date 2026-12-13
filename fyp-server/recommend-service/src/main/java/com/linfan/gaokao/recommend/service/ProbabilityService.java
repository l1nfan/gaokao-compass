package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.CategoryMapping;
import com.linfan.gaokao.recommend.dto.ProbabilityRequest;
import com.linfan.gaokao.recommend.mapper.ProbabilityDataMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

@Service
public class ProbabilityService {
    private final ProbabilityDataMapper dataMapper;
    private final RankConverter rankConverter;
    private final LineDiffCalculator calculator;
    private final ModelConfigService modelConfig;
    private record CacheKey(String province, int year, String category, String strategy, String version) {}
    private record Cached(long timestamp, CompletableFuture<AdmissionCatalog> future) {}
    // 每个索引含当年计划与前三年历史，仅保留最近使用的 4 个范围。相同键并发只加载一遍。
    private final Map<CacheKey, Cached> cache = new LinkedHashMap<>(8, 0.75f, true);

    public ProbabilityService(ProbabilityDataMapper dataMapper, RankConverter rankConverter,
                              LineDiffCalculator calculator, ModelConfigService modelConfig) {
        this.dataMapper = dataMapper;
        this.rankConverter = rankConverter;
        this.calculator = calculator;
        this.modelConfig = modelConfig;
    }

    ModelConfigService.Settings settings() { return modelConfig.settings(); }

    // 优化预览和确认需要同一事务内的真实版本，以便发现导入或参数变更。
    ModelConfigService.Settings freshSettings() { return modelConfig.load(); }

    AdmissionCatalog freshCatalog(String province, int year, String category, ModelConfigService.Settings settings) {
        if (year < 2022 || year > 2035) throw new BizException("高考年份不合法");
        return loadCatalog(province, year, category, settings.aggregateStrategy());
    }

    AdmissionCatalog catalog(String province, int year, String category, ModelConfigService.Settings settings) {
        if (year < 2022 || year > 2035) throw new BizException("高考年份不合法");
        var key = new CacheKey(province, year, category, settings.aggregateStrategy(), settings.dataVersion());
        Cached entry;
        boolean load = false;
        synchronized (cache) {
            long now = System.currentTimeMillis();
            entry = cache.get(key);
            if (entry == null || (entry.future.isDone() && now - entry.timestamp >= settings.cacheTtlMs())) {
                entry = new Cached(now, new CompletableFuture<>());
                cache.put(key, entry);
                if (cache.size() > 4) cache.remove(cache.keySet().iterator().next());
                load = true;
            }
        }
        if (load) {
            try {
                entry.future.complete(loadCatalog(province, year, category, settings.aggregateStrategy()));
            } catch (RuntimeException | Error ex) {
                entry.future.completeExceptionally(ex);
                synchronized (cache) { cache.remove(key, entry); }
                throw ex;
            }
        }
        try {
            return entry.future.join();
        } catch (CompletionException ex) {
            if (ex.getCause() instanceof RuntimeException cause) throw cause;
            throw ex;
        }
    }

    private AdmissionCatalog loadCatalog(String province, int year, String category, String strategy) {
        var plans = dataMapper.selectPlans(province, category, year);
        String coverage = dataMapper.planCoverage(province, category, year);
        if (plans.isEmpty() && dataMapper.countCategory(province, category) == 0) {
            var available = dataMapper.selectCategories(province, year - 1);
            throw new BizException("该省份没有「" + category + "」科类的录取数据"
                    + (available.isEmpty() ? "" : "，可用科类为" + String.join("、", available)));
        }
        var categories = CategoryMapping.withAliases(category);
        List<Map<String, Object>> scores = new ArrayList<>();
        for (int i = year - 3; i < year; i++) {
            var rows = dataMapper.selectYearTargets(province, categories, i);
            // 同年度已有目标科类时，不混入另一科类的数据。
            boolean exact = rows.stream().anyMatch(row -> category.equals(row.get("category")));
            for (var row : rows) {
                if (!exact || category.equals(row.get("category"))) scores.add(row);
            }
        }
        var mappings = plans.isEmpty() ? AdmissionMappings.empty() : new AdmissionMappings(
                dataMapper.verifiedMappings(province, category, year), dataMapper.schoolNames());
        return new AdmissionCatalog(plans, scores, coverage, category, strategy, year, calculator,
                calculator.controlLineMap(province, category, year - 3, year), mappings);
    }

    public Map<String, Object> evaluate(ProbabilityRequest request) {
        if (request == null) throw new BizException("请求参数不能为空");
        String province = requireText(request.getProvince(), "请选择考生省份");
        String category = requireText(request.getCategory(), "请选择科类");
        if (request.getExamYear() == null) throw new BizException("请选择高考年份");
        int year = request.getExamYear();
        requireText(request.getSchoolName(), "请选择目标院校");
        requireText(request.getMajorName(), "请选择目标专业");
        var grade = rankConverter.resolve(province, year, category, request.getScore(), request.getRank());
        if (grade.rank() == null) throw new BizException("请提供有效位次，或填写有对应一分一段数据的分数");
        var settings = settings();
        var catalog = catalog(province, year, category, settings);
        var result = evaluate(request, grade, catalog, settings);
        result.put("province", province);
        result.put("category", category);
        result.put("examYear", year);
        result.put("candidateRank", grade.rank());
        result.put("candidateScore", grade.score());
        result.put("model", "位次法权重 " + settings.weightRank() + "，线差法权重 " + settings.weightLine());
        result.put("modelVersion", settings.modelVersion());
        result.put("dataVersion", settings.dataVersion());
        result.put("note", "概率仅估计能否达到录取门槛，不能代表个人实际录取率。请核实当年招生计划与报考资格");
        if (catalog.historyMappingNote != null) result.put("historyMappingNote", catalog.historyMappingNote);
        return result;
    }

    Map<String, Object> evaluate(ProbabilityRequest request, RankConverter.ScoreRank grade,
                                 AdmissionCatalog catalog, ModelConfigService.Settings settings) {
        var matches = catalog.find(request);
        // 同组、同代码、同选科的多个培养方向可给出标明范围的组内估计，不替用户挑选某个方向。
        if (matches.size() > 1 && matches.stream().allMatch(t -> t.group().equals(matches.get(0).group())
                && t.text("schoolCode").equals(matches.get(0).text("schoolCode"))
                && t.text("majorCode").equals(matches.get(0).text("majorCode"))
                && t.text("enrollType").equals(matches.get(0).text("enrollType"))
                && t.text("subjectRequirement").equals(matches.get(0).text("subjectRequirement")))) {
            var target = matches.get(0);
            var eligibility = target.eligibility(request.getCategory(), request.getSubjectChoice(), null);
            if (!"MISMATCH".equals(eligibility.status())) {
                eligibility = new Eligibility("UNKNOWN", "同组包含多个培养方向，请核对具体项目和资格要求");
            }
            var summary = assess(target, eligibility, grade, catalog, settings, true);
            summary.remove("majorNote");
            summary.remove("planCount");
            summary.remove("tuition");
            summary.put("historyScope", target.scope() + "（未指定方向）");
            return summary;
        }
        if (matches.size() != 1) {
            Map<String, Object> missing = new LinkedHashMap<>();
            missing.put("schoolName", request.getSchoolName());
            missing.put("majorName", request.getMajorName());
            missing.put("available", false);
            missing.put("referenceOnly", catalog.referenceOnly);
            missing.put("planCoverage", catalog.coverage);
            String reason = !matches.isEmpty() ? "有多个招生项目，请补充批次、专业组、专业代码或项目方向"
                    : catalog.referenceOnly ? "没有匹配的历史录取记录" : "当年已收录的招生计划中未匹配到该项目";
            missing.put("eligibility", "UNKNOWN");
            missing.put("eligibilityNote", reason);
            missing.put("reason", reason);
            return missing;
        }
        var target = matches.get(0);
        var eligibility = target.eligibility(request.getCategory(), request.getSubjectChoice(), null);
        return assess(target, eligibility, grade, catalog, settings, true);
    }

    Map<String, Object> assess(AdmissionCatalog.Target target, Eligibility eligibility,
                               RankConverter.ScoreRank grade, AdmissionCatalog catalog,
                               ModelConfigService.Settings settings, boolean details) {
        Map<String, Object> result = new LinkedHashMap<>(target.row());
        result.put("eligibility", eligibility.status());
        result.put("eligibilityNote", eligibility.note());
        result.put("historyScope", target.scope());
        result.put("referenceOnly", target.referenceOnly());
        result.put("planCoverage", catalog.coverage);
        result.put("available", false);
        if ("MISMATCH".equals(eligibility.status())) {
            result.put("reason", eligibility.note());
        } else if (Eligibility.restricted(target.group().program().project())) {
            String note = target.group().program().project() + "有单独的报考条件，请核验资格";
            result.put("reason", note);
            result.put("eligibility", "UNKNOWN");
            result.put("eligibilityNote", note);
        } else if (grade.rank() == null) {
            result.put("reason", "缺少有效位次");
        } else {
            var model = target.model();
            if (model == null) {
                result.put("reason", target.scope().startsWith("暂无可比")
                        ? "该年份没有可比的历史录取记录" : "近三年可比的录取记录不足两年");
            } else {
                model.describe(result, model.predict(grade.rank(), grade.score(), settings), details);
            }
        }
        return result;
    }

    private String requireText(String value, String message) {
        if (!StringUtils.hasText(value)) throw new BizException(message);
        return value.trim();
    }
}
