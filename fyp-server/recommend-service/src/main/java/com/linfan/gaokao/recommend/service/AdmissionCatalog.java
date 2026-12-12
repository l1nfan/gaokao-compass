package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.recommend.dto.ProbabilityRequest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 一次加载某省年科的计划和过去三年录取明细，供推荐、单项评估和整份方案共用。
 * 招生计划的组号、专业代码属于该年，不能直接当成跨年稳定标识。
 */
final class AdmissionCatalog {
    private static final Pattern GROUP_DECORATION = Pattern.compile("[()（）\\s]");
    record Course(String school, String major) {}
    record Program(Course course, String batch, String project) {}
    record Group(Program program, String group) {}
    record Variant(Group group, String code, String type, String note, String subjects, Integer tuition) {}
    record Target(Map<String, Object> row, Group group, CutoffModel model,
                  String scope, boolean referenceOnly, Integer baselineRank) {
        String text(String key) { return value(row, key); }
        Eligibility eligibility(String category, String choice, Integer maxTuition) {
            return Eligibility.check(category, choice, text("subjectRequirement"), text("enrollType"),
                    text("majorNote"), referenceOnly, maxTuition != null && row.get("tuition") == null);
        }
    }

    private final List<Target> targets = new ArrayList<>();
    private final Map<Course, List<Target>> index = new HashMap<>();
    final boolean referenceOnly;
    final String coverage;
    final boolean mappedHistory;

    AdmissionCatalog(List<Map<String, Object>> plans, List<Map<String, Object>> scores,
                     String coverage, String category, String strategy, int examYear,
                     LineDiffCalculator calculator, Map<String, Integer> lines) {
        this.coverage = coverage == null ? "UNKNOWN" : coverage;
        this.referenceOnly = plans.isEmpty() && !"COMPLETE".equals(coverage);
        this.mappedHistory = scores.stream().anyMatch(row -> !category.equals(value(row, "category")));
        Map<Program, Map<Integer, Map<String, List<Map<String, Object>>>>> history = new LinkedHashMap<>();
        Map<Program, Integer> latest = new HashMap<>();
        for (var row : scores) {
            if (number(row, "minRank") == null || number(row, "minRank") < 1) continue;
            Group key = key(row);
            int year = number(row, "examYear");
            latest.merge(key.program, year, Math::max);
            history.computeIfAbsent(key.program, k -> new TreeMap<>())
                    .computeIfAbsent(year, k -> new HashMap<>())
                    .computeIfAbsent(key.group, k -> new ArrayList<>()).add(row);
        }

        Map<Variant, Map<String, Object>> variants = new LinkedHashMap<>();
        if (referenceOnly) {
            // 仅以每个项目最近可用年份的组别作为历史参考，不能暗示仍在招。
            history.forEach((program, years) -> years.get(latest.get(program)).values().forEach(rows -> {
                var row = TargetAggregator.choose(rows, strategy);
                variants.put(variant(row), row);
            }));
        } else {
            for (var row : plans) {
                if (number(row, "planCount") == null || number(row, "planCount") > 0) {
                    variants.putIfAbsent(variant(row), row);
                }
            }
        }

        Map<Program, String> singleGroups = new HashMap<>();
        for (var variant : variants.keySet()) {
            singleGroups.merge(variant.group.program, variant.group.group, (a, b) -> a.equals(b) ? a : "*");
        }
        for (var entry : variants.entrySet()) {
            var group = entry.getKey().group;
            var row = new LinkedHashMap<>(entry.getValue());
            var years = history.getOrDefault(group.program, Map.of());
            var matched = new ArrayList<Map<String, Object>>(3);
            Integer baselineRank = null;
            boolean approximate = false;
            boolean multiple = false;
            for (var groups : years.values()) {
                var pool = groups.get(group.group);
                // 若某一年存在其他同名组，绝不从别的组借用门槛。单一组换号时保留明确的近似标记。
                if (pool == null && groups.size() == 1 && !"*".equals(singleGroups.get(group.program))) {
                    pool = groups.values().iterator().next();
                    approximate = true;
                }
                if (pool == null) continue;
                multiple |= pool.size() > 1;
                matched.add(TargetAggregator.choose(pool, strategy));
                baselineRank = number(TargetAggregator.choose(pool, TargetAggregator.MEDIAN), "minRank");
            }
            if (!matched.isEmpty()) {
                var base = matched.get(matched.size() - 1);
                for (var field : List.of("schoolProvince", "is985", "is211")) {
                    if (base.get(field) != null) row.putIfAbsent(field, base.get(field));
                }
            }
            String scope = approximate ? "同批次同项目单一组跨年近似"
                    : group.group.isEmpty() ? "同批次同项目专业汇总" : "同批次同项目专业组";
            if (multiple) scope += "（组内方向汇总）";
            // 只缓存与考生成绩无关的模型参数及精简历史，不在每次推荐里重复拟合几万个项目。
            var model = CutoffModel.fit(matched, examYear, calculator, lines);
            Target target = new Target(row, group, model, scope, referenceOnly, baselineRank);
            targets.add(target);
            index.computeIfAbsent(group.program.course, k -> new ArrayList<>()).add(target);
        }
        targets.sort(Comparator.comparing((Target t) -> t.text("schoolName"))
                .thenComparing(t -> t.text("majorName")).thenComparing(t -> t.text("batch"))
                .thenComparing(t -> t.text("majorGroup")).thenComparing(t -> t.text("enrollType"))
                .thenComparing(t -> t.text("majorCode")).thenComparing(t -> t.text("majorNote")));
    }

    List<Target> targets() { return targets; }

    List<Target> find(ProbabilityRequest request) {
        Course course = new Course(request.getSchoolName().trim(), request.getMajorName().trim());
        return index.getOrDefault(course, List.of()).stream()
                .filter(t -> accepts(request.getSchoolCode(), t.text("schoolCode")))
                .filter(t -> accepts(request.getBatch(), t.text("batch")))
                .filter(t -> accepts(groupNumber(request.getMajorGroup()), t.group.group))
                .filter(t -> accepts(request.getEnrollType(), t.text("enrollType")))
                .filter(t -> accepts(request.getMajorCode(), t.text("majorCode")))
                .filter(t -> accepts(request.getMajorNote(), t.text("majorNote")))
                .toList();
    }

    static Group key(Map<String, Object> row) {
        var course = new Course(value(row, "schoolName"), value(row, "majorName"));
        var project = Eligibility.project(value(row, "enrollType"), value(row, "majorNote"));
        return new Group(new Program(course, value(row, "batch"), project), groupNumber(value(row, "majorGroup")));
    }

    private static Variant variant(Map<String, Object> row) {
        return new Variant(key(row), value(row, "majorCode"), value(row, "enrollType"),
                value(row, "majorNote"), value(row, "subjectRequirement"), number(row, "tuition"));
    }

    static String groupNumber(String group) {
        return group == null ? "" : GROUP_DECORATION.matcher(group).replaceAll("");
    }

    private static boolean accepts(String input, String actual) {
        return input == null || input.isBlank() || input.trim().equals(actual);
    }

    static String value(Map<String, Object> row, String key) {
        return Objects.toString(row.get(key), "").trim();
    }

    static Integer number(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value instanceof Boolean b) return b ? 1 : 0;
        return value instanceof Number n ? n.intValue() : null;
    }
}
