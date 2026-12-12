package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.recommend.service.AdmissionCatalog.Course;
import com.linfan.gaokao.recommend.service.AdmissionCatalog.Group;
import com.linfan.gaokao.recommend.service.AdmissionCatalog.Program;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.linfan.gaokao.recommend.service.AdmissionCatalog.groupNumber;
import static com.linfan.gaokao.recommend.service.AdmissionCatalog.value;

/** 只在指定生源省、目标年和科类的目录内生效。项目性质始终保持一致。 */
final class AdmissionMappings {
    record Entry(int year, Group group) {}
    private final Map<Entry, Set<Group>> links = new HashMap<>();
    private final Map<Entry, Set<Group>> owners = new HashMap<>();
    private final Map<String, String> previousNames = new HashMap<>();

    static AdmissionMappings empty() {
        return new AdmissionMappings(List.of(), List.of());
    }

    AdmissionMappings(List<Map<String, Object>> verified, List<Map<String, Object>> schools) {
        for (var row : verified) {
            int year = AdmissionCatalog.number(row, "historyYear");
            Group target = group(row, "target");
            Group source = group(row, "history");
            links.computeIfAbsent(new Entry(year, target), k -> new HashSet<>()).add(source);
            owners.computeIfAbsent(new Entry(year, source), k -> new HashSet<>()).add(target);
        }
        // 仅用校库中唯一、无重名冲突的更名关系。多校合并或连续更名需逐年人工核对。
        Map<String, Integer> oldNames = new HashMap<>();
        Map<String, Integer> newNames = new HashMap<>();
        Map<String, Map<String, Object>> byName = new HashMap<>();
        for (var row : schools) {
            String old = value(row, "previousName");
            String current = value(row, "currentName");
            byName.put(old, row);
            oldNames.merge(old, 1, Integer::sum);
            if (!current.isEmpty() && !old.equals(current)) newNames.merge(current, 1, Integer::sum);
        }
        for (var row : schools) {
            String old = value(row, "previousName");
            String current = value(row, "currentName");
            if (old.isEmpty() || current.isEmpty() || old.equals(current) || newNames.containsKey(old)
                    || oldNames.get(old) != 1 || newNames.get(current) != 1) continue;
            // 旧名和新名均有资料时，要求归属地、性质与官网或地址同时一致。
            var existing = byName.get(current);
            if (existing == null || (oldNames.get(current) == 1 && value(existing, "currentName").isEmpty()
                    && same(row, existing, "province") && same(row, existing, "city") && same(row, existing, "ownership")
                    && (same(row, existing, "website") || same(row, existing, "address")))) {
                previousNames.put(current, old);
            }
        }
    }

    private boolean same(Map<String, Object> a, Map<String, Object> b, String key) {
        String field = value(a, key);
        return !field.isBlank() && !field.equals("未知") && field.equals(value(b, key));
    }

    private Group group(Map<String, Object> row, String prefix) {
        var course = new Course(value(row, prefix + "School"), value(row, prefix + "Major"));
        var program = new Program(course, value(row, prefix + "Batch"), value(row, "project"));
        return new Group(program, groupNumber(value(row, prefix + "Group")));
    }

    Set<Group> sources(int year, Group target) {
        return links.isEmpty() ? Set.of() : links.getOrDefault(new Entry(year, target), Set.of());
    }

    boolean canUse(int year, Group source, Group target) {
        if (owners.isEmpty()) return true;
        var mapped = owners.get(new Entry(year, source));
        return mapped == null || (mapped.size() == 1 && mapped.contains(target));
    }

    Program underPreviousName(Program program) {
        String name = previousNames.get(program.course().school());
        return name == null ? null : new Program(new Course(name, program.course().major()),
                program.batch(), program.project());
    }
}
