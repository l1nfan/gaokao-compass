package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import com.linfan.gaokao.recommend.mapper.ParentBindingMapper;
import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.recommend.mapper.ProfileDataMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;


/** 当年计划和历史参考分别筛选，参考项不占在招推荐的数量。 */
@Service
public class RecommendationService {
    private final ProfileDataMapper profileMapper;
    private final ParentBindingMapper bindings;
    private final RankConverter rankConverter;
    private final ProbabilityService probability;

    public RecommendationService(ProfileDataMapper profileMapper, ParentBindingMapper bindings,
                                 RankConverter rankConverter, ProbabilityService probability) {
        this.profileMapper = profileMapper;
        this.bindings = bindings;
        this.rankConverter = rankConverter;
        this.probability = probability;
    }

    public Map<String, Object> recommend(RecommendRequest request) {
        return run(request, null);
    }

    public Map<String, Object> simulate(RecommendRequest request, int step) {
        if (step != 1 && step != 5 && step != 10) throw new BizException("模拟步长仅支持 1、5 或 10 分");
        return run(request, step);
    }

    private Map<String, Object> run(RecommendRequest request, Integer simulationStep) {
        if (request == null) throw new BizException("请填写推荐条件");
        Long userId = UserContext.getUserId();
        if (Constants.ROLE_PARENT.equals(UserContext.getRole())) {
            Long student = request.getStudentUserId();
            if (student == null || bindings.countBinding(userId, student) == 0) {
                throw new BizException("请先选择一位已绑定的考生");
            }
            userId = student;
        } else if (request.getStudentUserId() != null) {
            throw new BizException("仅家长可选择已绑定的考生");
        }
        Map<String, Object> profile = userId == null ? null : profileMapper.selectByUserId(userId);
        if (profile == null) profile = Map.of();

        String province = firstText(request.getProvince(), profile.get("province"));
        String category = firstText(request.getCategory(), profile.get("category"));
        Integer examYear = request.getExamYear() != null
                ? request.getExamYear() : toInt(profile.get("examYear"));
        if (examYear == null) {
            throw new BizException("请选择高考年份");
        }
        if (!StringUtils.hasText(province) || !StringUtils.hasText(category)) {
            throw new BizException("请先完善考生档案，或手动填写高考省份与科类");
        }
        province = province.trim();
        category = category.trim();
        Integer score = request.getScore();
        Integer rank = request.getRank();
        // 分数和位次同源，不能将本次输入与另一个年份、科类或省份的成绩拼接。
        if (score == null && rank == null && province.equals(profile.get("province"))
                && category.equals(profile.get("category")) && examYear.equals(toInt(profile.get("examYear")))) {
            score = toInt(profile.get("score"));
            rank = toInt(profile.get("rankNo"));
        }
        if (score == null && rank == null) {
            throw new BizException("请先完善考生档案，或填写高考分数/位次");
        }
        RankConverter.ScoreRank resolved = rankConverter.resolve(province, examYear, category, score, rank);
        Integer candidateRank = resolved.rank();
        Integer candidateScore = resolved.score();
        if (candidateRank == null) {
            throw rankConverter.missingRank(province, examYear, category, candidateScore);
        }

        var settings = probability.settings();
        var catalog = probability.catalog(province, examYear, category, settings);
        boolean sameScope = province.equals(profile.get("province")) && category.equals(profile.get("category"))
                && examYear.equals(toInt(profile.get("examYear")));
        // 省略选科时沿用同范围档案，显式清空时按未填写核验。
        String choice = request.getSubjectChoice() == null && sameScope
                ? str(profile.get("subjectChoice")) : request.getSubjectChoice();
        boolean preferences = !Boolean.FALSE.equals(request.getUsePreferences());
        List<String> preferredProvinces = preferences && !StringUtils.hasText(request.getSchoolProvince())
                ? splitPreference(profile.get("preferredProvinces")) : List.of();
        List<String> preferredMajors = preferences && !StringUtils.hasText(request.getMajorKeyword())
                ? splitPreference(profile.get("preferredMajors")) : List.of();
        List<String> preferredCities = preferences && !StringUtils.hasText(request.getSchoolProvince())
                ? splitPreference(profile.get("preferredCities")) : List.of();
        Integer maxTuition = request.getMaxTuition();
        if (maxTuition == null && preferences) maxTuition = toInt(profile.get("maxTuition"));
        if (maxTuition != null && maxTuition < 0) throw new BizException("学费上限不能为负数");
        List<Map<String, Object>> scored = new ArrayList<>();
        // 同名甚至同组的不同培养方向必须关联各自的模型，不能按院校专业名称合并。
        var models = new IdentityHashMap<Map<String, Object>, CutoffModel>();
        var cityFlags = new IdentityHashMap<Map<String, Object>, Boolean>();
        List<Map<String, Object>> pending = new ArrayList<>();
        int ineligible = 0;
        for (var target : catalog.targets()) {
            var row = target.row();
            if (!matchesFilters(row, request, preferredProvinces, preferredMajors)) continue;
            Integer tuition = toInt(row.get("tuition"));
            if (maxTuition != null && tuition != null && tuition > maxTuition) continue;
            var eligibility = target.eligibility(category, choice, maxTuition);
            if ("MISMATCH".equals(eligibility.status())) {
                ineligible++;
                continue;
            }
            var item = probability.assess(target, eligibility, resolved, catalog, settings, false);
            cityFlags.put(item, AdmissionCatalog.cityMatches(target.text("city"), target.text("schoolProvince"),
                    preferredCities));
            if (Boolean.TRUE.equals(item.get("available"))) {
                scored.add(item);
                models.put(item, target.model());
            } else pending.add(item);
        }
        int limit = request.getLimitPerLayer() == null || request.getLimitPerLayer() <= 0
                ? settings.defaultLimit() : Math.min(request.getLimitPerLayer(), 30);
        // 意向城市是软偏好：匹配项不足一层时补入其他城市，并优先展示匹配项。
        boolean cityFallback = false;
        long cityHits = 0;
        if (!preferredCities.isEmpty()) {
            int total = scored.size() + pending.size();
            cityHits = cityFlags.values().stream().filter(Boolean::booleanValue).count();
            if (cityHits < total && cityHits < limit) {
                cityFallback = true;
            } else if (cityHits < total) {
                scored.removeIf(item -> !Boolean.TRUE.equals(cityFlags.get(item)));
                pending.removeIf(item -> !Boolean.TRUE.equals(cityFlags.get(item)));
                models.keySet().retainAll(scored);
            }
        }
        var references = historicalReferences(catalog, request, preferredProvinces, preferredMajors,
                preferredCities, candidateRank, limit);
        if (scored.isEmpty() && pending.isEmpty() && references.isEmpty()) {
            String hint = ineligible > 0 ? "所选科目与招生要求不一致，请核对选科组合"
                    : "请核对专业、批次和地区，或尝试关闭档案偏好筛选";
            throw new BizException("没有符合条件的推荐结果。" + hint);
        }

        List<Map<String, Object>> chong = sortAndLimit(scored, "冲", limit, cityFlags, cityFallback);
        List<Map<String, Object>> wen = sortAndLimit(scored, "稳", limit, cityFlags, cityFallback);
        List<Map<String, Object>> bao = sortAndLimit(scored, "保", limit, cityFlags, cityFallback);

        var visible = new ArrayList<Map<String, Object>>(wen);
        visible.addAll(chong);
        visible.addAll(bao);
        if (simulationStep != null) {
            return ScoreSimulation.compare(province, examYear, category, resolved, simulationStep,
                    rankConverter, settings, catalog, models, visible, pending.size());
        }
        for (var item : visible) {
            item.put("evidence", models.get(item).evidence(item.get("pLine") != null, settings));
        }

        Map<String, Object> layers = new LinkedHashMap<>();
        layers.put("chong", layer("冲", chong));
        layers.put("wen", layer("稳", wen));
        layers.put("bao", layer("保", bao));
        layers.put("pending", layer("待评估", pending.subList(0, Math.min(limit, pending.size()))));

        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("province", province);
        candidate.put("category", category);
        candidate.put("examYear", examYear);
        candidate.put("score", candidateScore);
        candidate.put("rank", candidateRank);
        candidate.put("subjectChoice", choice);
        candidate.put("studentUserId", request.getStudentUserId());
        candidate.put("maxTuition", maxTuition);
        candidate.put("fromProfile", profile != null && !profile.isEmpty());
        result.put("candidate", candidate);
        result.put("baseYear", examYear - 1);
        result.put("referenceOnly", catalog.referenceOnly);
        result.put("planCoverage", catalog.coverage);
        result.put("pendingCount", pending.size());
        result.put("excludedBySubjects", ineligible);
        result.put("dataVersion", settings.dataVersion());
        result.put("modelVersion", settings.modelVersion());
        result.put("candidatePool", catalog.targets().size());
        result.put("matchedCount", scored.size() + pending.size());
        result.put("limitPerLayer", limit);
        result.put("layers", layers);
        if (cityFallback) {
            result.put("cityFallbackNote", "意向城市「" + String.join("、", preferredCities)
                    + "」当前可匹配的当年计划只有 " + cityHits + " 项，已补充其他城市，并优先展示匹配项。");
        }
        if (catalog.singleYearFallback) {
            result.put("historyNote", "部分项目只有 1 年可比录取记录，概率为降级估计，仅供参考");
        }
        if (!references.isEmpty()) result.put("historicalReferences", references);
        result.put("filters", filtersEcho(request));
        Map<String, Object> appliedPreferences = new LinkedHashMap<>();
        if (preferredProvinces != null && !preferredProvinces.isEmpty()) {
            appliedPreferences.put("provinces", preferredProvinces);
        }
        if (preferredMajors != null && !preferredMajors.isEmpty()) {
            appliedPreferences.put("majors", preferredMajors);
        }
        if (maxTuition != null) appliedPreferences.put("maxTuition", maxTuition);
        if (!preferredCities.isEmpty()) appliedPreferences.put("cities", preferredCities);
        if (!appliedPreferences.isEmpty()) {
            result.put("preferencesApplied", appliedPreferences);
            if (preferences) result.put("preferenceNote", profile.get("preferenceNote"));
        }
        if (catalog.historyMappingNote != null) result.put("historyMappingNote", catalog.historyMappingNote);
        result.put("note", catalog.referenceOnly ? "暂无当年招生计划，仅展示历史参考，不能据此判断当年是否招生"
                : "各档只包含已收录的当年计划，已知选科冲突项已排除，请另核对资格及招生章程");
        return result;
    }

    /** 只保留位次最接近的少量历史项目。无当年计划，不能核验学费、选科或报考资格。 */
    private Map<String, Object> historicalReferences(AdmissionCatalog catalog, RecommendRequest request,
                                                      List<String> provinces, List<String> majors,
                                                      List<String> cities, int rank, int limit) {
        if (catalog.historicalReferences().isEmpty()) return Map.of();
        Comparator<Map<String, Object>> order = Comparator
                .comparingInt((Map<String, Object> row) -> Math.abs(rank - toInt(row.get("minRank"))))
                .thenComparingInt(row -> -toInt(row.get("examYear")))
                .thenComparing(row -> AdmissionCatalog.value(row, "schoolName"))
                .thenComparing(row -> AdmissionCatalog.value(row, "majorName"))
                .thenComparing(row -> AdmissionCatalog.value(row, "batch"))
                .thenComparing(row -> AdmissionCatalog.value(row, "majorGroup"));
        var nearest = new PriorityQueue<>(limit, order.reversed());
        int count = 0;
        for (var row : catalog.historicalReferences()) {
            if (!matchesFilters(row, request, provinces, majors)) continue;
            if (!AdmissionCatalog.cityMatches(AdmissionCatalog.value(row, "city"),
                    AdmissionCatalog.value(row, "schoolProvince"), cities)) continue;
            count++;
            if (nearest.size() == limit && order.compare(row, nearest.peek()) >= 0) continue;
            if (nearest.size() == limit) nearest.poll();
            nearest.offer(row);
        }
        if (nearest.isEmpty()) return Map.of();
        var items = new ArrayList<Map<String, Object>>(nearest.size());
        for (var row : nearest.stream().sorted(order).toList()) {
            var item = new LinkedHashMap<>(row);
            item.put("referenceOnly", true);
            item.put("available", false);
            items.add(item);
        }
        var layer = layer("历史参考", items);
        layer.put("matchedCount", count);
        return layer;
    }

    private List<Map<String, Object>> sortAndLimit(List<Map<String, Object>> scored, String bucket, int limit,
                                                   Map<Map<String, Object>, Boolean> cityFlags, boolean cityFallback) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> item : scored) {
            if (bucket.equals(item.get("bucket"))) {
                list.add(item);
            }
        }
        Comparator<Map<String, Object>> order;
        if ("保".equals(bucket)) {
            // 保底档概率普遍接近 100%，按预测门槛位次从难到易排序，优先展示与考生最接近的保底选项
            order = Comparator.comparingInt((Map<String, Object> a) -> toIntSafe(a.get("predictedRank")));
        } else {
            order = Comparator.comparingDouble((Map<String, Object> m) ->
                    ((Number) m.get("probability")).doubleValue()).reversed();
        }
        if (cityFallback) {
            // 放宽城市后仍让匹配城市的项目排在前面。
            order = Comparator.comparing((Map<String, Object> m) -> Boolean.TRUE.equals(cityFlags.get(m)))
                    .reversed().thenComparing(order);
        }
        list.sort(order);
        return list.size() > limit ? new ArrayList<>(list.subList(0, limit)) : list;
    }

    private int toIntSafe(Object value) {
        Integer v = toInt(value);
        return v == null ? Integer.MAX_VALUE : v;
    }

    private Map<String, Object> layer(String label, List<Map<String, Object>> items) {
        Map<String, Object> layer = new LinkedHashMap<>();
        layer.put("label", label);
        layer.put("count", items.size());
        layer.put("items", items);
        return layer;
    }

    private Map<String, Object> filtersEcho(RecommendRequest request) {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("majorKeyword", request.getMajorKeyword());
        filters.put("schoolKeyword", request.getSchoolKeyword());
        filters.put("schoolProvince", request.getSchoolProvince());
        filters.put("batch", request.getBatch());
        filters.put("enrollType", request.getEnrollType());
        filters.put("is985", request.getIs985());
        filters.put("is211", request.getIs211());
        filters.put("excludeSpecial", request.getExcludeSpecial());
        return filters;
    }

    private boolean matchesFilters(Map<String, Object> row, RecommendRequest request,
                                   List<String> preferredProvinces, List<String> preferredMajors) {
        String majorName = str(row.get("majorName"));
        String schoolName = str(row.get("schoolName"));
        String schoolProvince = str(row.get("schoolProvince"));
        String batch = str(row.get("batch"));
        String majorNote = str(row.get("majorNote"));
        if (StringUtils.hasText(request.getMajorKeyword())) {
            if (majorName == null || !majorName.contains(request.getMajorKeyword().trim())) {
                return false;
            }
        } else if (preferredMajors != null && !preferredMajors.isEmpty()) {
            if (majorName == null) {
                return false;
            }
            boolean matched = false;
            for (String major : preferredMajors) {
                if (majorName.contains(major)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                return false;
            }
        }
        if (StringUtils.hasText(request.getSchoolKeyword())
                && (schoolName == null || !schoolName.contains(request.getSchoolKeyword().trim()))) {
            return false;
        }
        if (StringUtils.hasText(request.getSchoolProvince())) {
            if (!request.getSchoolProvince().trim().equals(schoolProvince)) {
                return false;
            }
        } else if (preferredProvinces != null && !preferredProvinces.isEmpty()
                && !preferredProvinces.contains(schoolProvince)) {
            return false;
        }
        if (StringUtils.hasText(request.getBatch()) && !request.getBatch().trim().equals(batch)) {
            return false;
        }
        if (StringUtils.hasText(request.getEnrollType())
                && !request.getEnrollType().trim().equals(row.get("enrollType"))) return false;
        if (request.getIs985() != null && !request.getIs985().equals(toInt(row.get("is985")))) {
            return false;
        }
        if (request.getIs211() != null && !request.getIs211().equals(toInt(row.get("is211")))) {
            return false;
        }
        return !Boolean.TRUE.equals(request.getExcludeSpecial())
                || !"合作或高收费".equals(Eligibility.project(str(row.get("enrollType")), majorNote));
    }

    private String firstText(String value, Object fallback) {
        if (StringUtils.hasText(value)) {
            return value.trim();
        }
        return fallback == null ? null : String.valueOf(fallback);
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 家庭偏好以逗号/顿号/分号/空白分隔，去重后保留顺序。
     */
    private List<String> splitPreference(Object value) {
        List<String> result = new ArrayList<>();
        if (value == null) {
            return result;
        }
        for (String part : String.valueOf(value).split("[,，、;；\\s]+")) {
            String item = part.trim();
            if (!item.isEmpty() && !result.contains(item)) {
                result.add(item);
            }
        }
        return result;
    }

    private Integer toInt(Object value) {
        if (value == null) {
            return null;
        }
        // MySQL Connector/J 默认把 TINYINT(1) 映射成 Boolean（is_985 / is_211 等列）
        if (value instanceof Boolean) {
            return ((Boolean) value) ? 1 : 0;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }

}
