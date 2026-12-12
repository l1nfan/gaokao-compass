package com.linfan.gaokao.analysis.service;

import com.linfan.gaokao.common.BizException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ConfigPolicy {
    private ConfigPolicy() {}

    /** 对按键排序的完整可编辑快照取摘要，不依赖数据库时间戳的精度。 */
    static String version(List<Map<String, Object>> current) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var row : current) {
                String value = (String) row.get("configValue");
                String field = row.get("configKey") + ":" + value.length() + ":" + value;
                digest.update(field.getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static Map<String, String> validate(List<Map<String, Object>> current, List<Map<String, String>> items) {
        if (items == null || items.isEmpty()) {
            throw new BizException("请提供要更新的配置项");
        }
        Map<String, String> values = new HashMap<>();
        current.forEach(row -> values.put((String) row.get("configKey"), (String) row.get("configValue")));
        String version = version(current);
        Map<String, String> changes = new LinkedHashMap<>();
        for (var item : items) {
            if (item == null || !values.containsKey(item.get("configKey")) || item.get("configValue") == null) {
                throw new BizException("缺少配置值或配置项不可编辑");
            }
            String key = item.get("configKey");
            String value = item.get("configValue").trim();
            // 兼容旧脚本的局部更新。管理页提交整个快照时必须校验版本。
            if ((items.size() == current.size() || item.containsKey("version"))
                    && !version.equals(item.get("version"))) {
                throw new BizException("配置版本已变化，请刷新后重试");
            }
            if (value.length() > 255 || changes.putIfAbsent(key, value) != null) {
                throw new BizException("配置重复或超出 255 字符限制：" + key);
            }
        }
        values.putAll(changes);
        double rank = fraction(values, "probability.weight.rank");
        double line = fraction(values, "probability.weight.line");
        if (rank + line <= 0) {
            throw new BizException("位次法与线差法权重不能同时为零");
        }
        double bao = fraction(values, "probability.threshold.bao");
        double wen = fraction(values, "probability.threshold.wen");
        if (wen <= 0 || bao <= wen) {
            throw new BizException("阈值需要满足 0 < 稳 < 保 ≤ 1");
        }
        integer(values, "recommend.limit.per.layer", 1, 30);
        integer(values, "recommend.cache.ttl.seconds", 60, 3600);
        if (!Set.of("EASIEST", "HARDEST", "MEDIAN").contains(values.getOrDefault("model.aggregate.strategy", ""))) {
            throw new BizException("聚合策略仅支持 EASIEST、HARDEST、MEDIAN");
        }
        if (!Set.of("true", "false").contains(values.getOrDefault("data.dedup.enabled", ""))) {
            throw new BizException("去重标记仅支持 true 或 false");
        }
        return changes;
    }

    private static double fraction(Map<String, String> values, String key) {
        try {
            double value = Double.parseDouble(values.getOrDefault(key, ""));
            if (value >= 0 && value <= 1) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // 统一返回配置字段及合法范围
        }
        throw new BizException(key + " 应为 0 到 1 之间的数值");
    }

    private static void integer(Map<String, String> values, String key, int min, int max) {
        try {
            int value = Integer.parseInt(values.get(key));
            if (value >= min && value <= max) {
                return;
            }
        } catch (NumberFormatException ignored) {
            // 统一返回配置字段及合法范围
        }
        throw new BizException(key + " 应为 " + min + " 到 " + max + " 之间的整数");
    }
}
