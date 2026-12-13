package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.recommend.dto.ProbabilityRequest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 一次加载某省年科的计划和过去三年录取明细，供推荐、单项评估和整份方案共用。
 * 招生计划的组号、专业代码属于该年，不能直接当成跨年稳定标识。
 */
final class AdmissionCatalog {
    private static final Pattern GROUP_DECORATION = Pattern.compile("[()（）\\s]");
    private static final Set<String> MUNICIPALITIES = Set.of("北京", "上海", "天津", "重庆");
    // 原始归档自 2022 年开始，2023 及以前的目标年不可能凑满两年可比记录。
    private static final int SINGLE_YEAR_FALLBACK_MAX_YEAR = 2023;
    record Course(String school, String major) {}
    record Program(Course course, String batch, String project) {}
    record Group(Program program, String group) {}
    record Variant(Group group, String code, String type, String note, String subjects, Integer tuition) {}
    private record Match(Group source, List<Map<String, Object>> rows, boolean inferred, boolean mapped) {}
    record Target(Map<String, Object> row, Group group, CutoffModel model,
                  String scope, boolean referenceOnly, Integer baselineRank) {
        String text(String key) { return value(row, key); }
        Eligibility eligibility(String category, String choice, Integer maxTuition) {
            return Eligibility.check(category, choice, text("subjectRequirement"), text("enrollType"),
                    text("majorNote"), referenceOnly, maxTuition != null && row.get("tuition") == null);
        }
    }

    private final List<Target> targets = new ArrayList<>();
    private final List<Map<String, Object>> historicalReferences = new ArrayList<>();
    private final Map<Course, List<Target>> index = new HashMap<>();
    final boolean referenceOnly;
    final String coverage;
    final String historyMappingNote;
    /** 至少一个目标使用了只有 1 年可比记录的降级模型。 */
    final boolean singleYearFallback;

    AdmissionCatalog(List<Map<String, Object>> plans, List<Map<String, Object>> scores,
                     String coverage, String category, String strategy, int examYear,
                     LineDiffCalculator calculator, Map<String, Integer> lines) {
        this(plans, scores, coverage, category, strategy, examYear, calculator, lines, AdmissionMappings.empty());
    }

    AdmissionCatalog(List<Map<String, Object>> plans, List<Map<String, Object>> scores,
                     String coverage, String category, String strategy, int examYear,
                     LineDiffCalculator calculator, Map<String, Integer> lines, AdmissionMappings mappings) {
        this.coverage = coverage == null ? "UNKNOWN" : coverage;
        this.referenceOnly = plans.isEmpty() && !"COMPLETE".equals(coverage);
        var fallbackCategories = new TreeSet<String>();
        Map<Program, TreeMap<Integer, Map<String, List<Map<String, Object>>>>> history = new LinkedHashMap<>();
        for (var row : scores) {
            if (number(row, "minRank") == null || number(row, "minRank") < 1 || number(row, "minScore") == null) continue;
            Group key = key(row);
            int year = number(row, "examYear");
            if (year < examYear - 3 || year >= examYear) continue;
            if (!category.equals(value(row, "category"))) {
                fallbackCategories.add(year + " 年" + value(row, "category"));
            }
            history.computeIfAbsent(key.program, k -> new TreeMap<>())
                    .computeIfAbsent(year, k -> new HashMap<>())
                    .computeIfAbsent(key.group, k -> new ArrayList<>()).add(row);
        }
        this.historyMappingNote = fallbackCategories.isEmpty() ? null
                : "缺少对应科类的年份按" + String.join("、", fallbackCategories) + "近似匹配，仅供参考";

        Map<Variant, Map<String, Object>> variants = new LinkedHashMap<>();
        Set<Program> represented = new HashSet<>();
        Map<String, Set<String>> schoolBatches = new HashMap<>();
        if (referenceOnly) {
            // 仅以每个项目最近可用年份的组别作为历史参考，不能暗示仍在招。
            history.forEach((program, years) -> years.lastEntry().getValue().values().forEach(rows -> {
                var row = TargetAggregator.choose(rows, strategy);
                variants.put(variant(row), row);
            }));
        } else {
            for (var row : plans) {
                var variant = variant(row);
                // 计划明确为零的项目也不应回退到历史参考。
                var program = variant.group.program;
                represented.add(program);
                schoolBatches.computeIfAbsent(program.course.school, k -> new HashSet<>()).add(program.batch);
                if (number(row, "planCount") == null || number(row, "planCount") > 0) {
                    variants.putIfAbsent(variant, row);
                }
            }
        }

        Map<Program, String> singleGroups = new HashMap<>();
        for (var variant : variants.keySet()) {
            singleGroups.merge(variant.group.program, variant.group.group, (a, b) -> a.equals(b) ? a : "*");
        }
        boolean singleYearUsed = false;
        for (var entry : variants.entrySet()) {
            var group = entry.getKey().group;
            var row = new LinkedHashMap<>(entry.getValue());
            var previous = mappings.underPreviousName(group.program);
            if (previous != null && schoolBatches.containsKey(previous.course.school)) previous = null;
            boolean single = !"*".equals(singleGroups.get(group.program));
            var matched = new ArrayList<Map<String, Object>>(3);
            var sources = new ArrayList<String>();
            Integer baselineRank = null;
            boolean approximate = false;
            boolean multiple = false;
            boolean changedCategory = false;
            for (int year = examYear - 3; year < examYear; year++) {
                var match = match(history, mappings, year, group, previous, single);
                if (match == null) continue;
                if (match.mapped) {
                    var from = match.source.program;
                    sources.add(year + " 年 " + from.course.school + " · " + from.course.major + " · "
                            + from.batch + (match.source.group.isEmpty() ? "" : " · " + match.source.group + " 组"));
                    represented.add(from);
                }
                approximate |= match.inferred;
                multiple |= match.rows.size() > 1;
                var sample = TargetAggregator.choose(match.rows, strategy);
                changedCategory |= !category.equals(value(sample, "category"));
                matched.add(sample);
                baselineRank = number(TargetAggregator.choose(match.rows, TargetAggregator.MEDIAN), "minRank");
            }
            if (!matched.isEmpty()) {
                var base = matched.get(matched.size() - 1);
                row.put("baseYear", base.get("examYear"));
                row.put("baseMinScore", base.get("minScore"));
                row.put("baseMinRank", base.get("minRank"));
                for (var field : List.of("schoolProvince", "is985", "is211")) {
                    if (base.get(field) != null) row.putIfAbsent(field, base.get(field));
                }
            }
            row.put("rankSamples", matched.size());
            if (!sources.isEmpty()) row.put("mappedSources", sources);
            String scope = evidence(matched, group, !sources.isEmpty(), approximate, multiple, changedCategory);
            // 只缓存与考生成绩无关的模型参数及精简历史，不在每次推荐里重复拟合几万个项目。
            // 2022–2023 的目标年只有 1 年可比记录；仍给出降级概率，但必须在依据里标明。
            boolean allowSingle = !referenceOnly && examYear <= SINGLE_YEAR_FALLBACK_MAX_YEAR && matched.size() == 1;
            var model = CutoffModel.fit(matched, examYear, group.program.batch, calculator, lines, allowSingle);
            if (allowSingle && model != null) singleYearUsed = true;
            Target target = new Target(row, group, model, scope, referenceOnly, baselineRank);
            targets.add(target);
            index.computeIfAbsent(group.program.course, k -> new ArrayList<>()).add(target);
        }
        // 部分计划不应遮住其他项目的历史记录。这些行不进入当年评估、志愿匹配和回测索引。
        if (!referenceOnly && !"COMPLETE".equals(coverage)) {
            history.forEach((program, years) -> {
                if (represented.contains(program)) return;
                // 未核验的归档库中，同校同批计划已存在时，不主动补出往年开设但可能已停招的专业。
                if (!"PARTIAL".equals(coverage)
                        && schoolBatches.getOrDefault(program.course.school, Set.of()).contains(program.batch)) return;
                for (var rows : years.lastEntry().getValue().values()) {
                    historicalReferences.add(TargetAggregator.choose(rows, strategy));
                }
            });
        }
        this.singleYearFallback = singleYearUsed;
        targets.sort(Comparator.comparing((Target t) -> t.text("schoolName"))
                .thenComparing(t -> t.text("majorName")).thenComparing(t -> t.text("batch"))
                .thenComparing(t -> t.text("majorGroup")).thenComparing(t -> t.text("enrollType"))
                .thenComparing(t -> t.text("majorCode")).thenComparing(t -> t.text("majorNote")));
    }

    List<Target> targets() { return targets; }
    List<Map<String, Object>> historicalReferences() { return historicalReferences; }

    private static Match match(Map<Program, TreeMap<Integer, Map<String, List<Map<String, Object>>>>> history,
                               AdmissionMappings mappings, int year, Group target, Program previous, boolean single) {
        var links = mappings.sources(year, target);
        // 指定年份的人工映射优先于同号匹配。映射冲突或指定记录缺失时不猜测。
        if (links.size() > 1) return null;
        Group source = links.isEmpty() ? target : links.iterator().next();
        var years = history.get(source.program);
        var groups = years == null ? null : years.get(year);
        if (groups == null && links.isEmpty() && previous != null) {
            source = new Group(previous, target.group);
            years = history.get(previous);
            groups = years == null ? null : years.get(year);
        }
        if (groups == null) return null;
        var rows = groups.get(source.group);
        // 单一组换号时保留近似标记。年内有多个同名组时不从其他组借用门槛。
        boolean inferred = rows == null && links.isEmpty() && groups.size() == 1 && single;
        if (inferred) {
            source = new Group(source.program, groups.keySet().iterator().next());
            rows = groups.get(source.group);
        }
        if (rows == null || !mappings.canUse(year, source, target)) return null;
        return new Match(source, rows, inferred, !links.isEmpty() || !source.program.equals(target.program));
    }

    private static String evidence(List<Map<String, Object>> matched, Group group, boolean mapped,
                                   boolean approximate, boolean multiple, boolean changedCategory) {
        if (matched.isEmpty()) return "暂无可比年份";
        var years = new ArrayList<String>();
        for (var row : matched) years.add(value(row, "examYear"));
        String scope = matched.size() + " 年（" + String.join("/", years) + "）";
        if (mapped) scope += " · 跨年映射";
        if (approximate) scope += " · 组号近似";
        if (changedCategory) scope += " · 科类近似";
        if (!mapped && !approximate) scope += group.group.isEmpty() ? " · 专业汇总" : " · 同组号";
        if (multiple) scope += " · 组内方向汇总";
        if (matched.size() == 1) scope += " · 仅 1 年可比";
        return scope;
    }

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

    /**
     * 意向城市匹配：忽略“市”后缀；北京/上海/天津/重庆的区名按学校省份匹配。
     * 城市未知时返回 true，避免因数据缺失把整个结果清空。
     */
    static boolean cityMatches(String city, String schoolProvince, List<String> preferredCities) {
        if (preferredCities == null || preferredCities.isEmpty()) return true;
        String actual = city == null ? "" : city.trim();
        if (actual.isEmpty()) return true;
        String province = schoolProvince == null ? "" : schoolProvince.trim();
        for (String preferred : preferredCities) {
            String target = normalizeCity(preferred);
            if (target.isEmpty()) continue;
            if (target.equals(normalizeCity(actual))) return true;
            if (MUNICIPALITIES.contains(target) && target.equals(normalizeCity(province))) return true;
        }
        return false;
    }

    private static String normalizeCity(String value) {
        String text = value == null ? "" : value.trim();
        return text.endsWith("市") ? text.substring(0, text.length() - 1).trim() : text;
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
