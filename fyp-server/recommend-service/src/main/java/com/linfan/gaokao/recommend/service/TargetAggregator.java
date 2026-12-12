package com.linfan.gaokao.recommend.service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 只能在同一年度、批次、专业组、项目性质的可比明细内选择门槛。 */
public final class TargetAggregator {
    public static final String EASIEST = "EASIEST";
    public static final String HARDEST = "HARDEST";
    public static final String MEDIAN = "MEDIAN";

    private TargetAggregator() {}

    public static String normalize(String raw) {
        return switch (raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT)) {
            case HARDEST -> HARDEST;
            case MEDIAN -> MEDIAN;
            default -> EASIEST;
        };
    }

    static Map<String, Object> choose(List<Map<String, Object>> rows, String strategy) {
        if (rows.size() == 1) return rows.get(0);
        int index = switch (normalize(strategy)) {
            case HARDEST -> 0;
            case MEDIAN -> (rows.size() - 1) / 2;
            default -> rows.size() - 1;
        };
        return rows.stream().sorted(Comparator
                .comparingInt((Map<String, Object> row) -> ((Number) row.get("minRank")).intValue())
                .thenComparingInt(row -> ((Number) row.get("minScore")).intValue())
                .thenComparing(row -> String.valueOf(row.get("majorNote"))))
                .skip(index).findFirst().orElseThrow();
    }
}
