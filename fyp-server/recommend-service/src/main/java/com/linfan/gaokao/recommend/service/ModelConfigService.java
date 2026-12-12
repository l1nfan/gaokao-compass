package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.recommend.mapper.ConfigMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型参数服务：把管理后台 sys_config 中的概率/推荐参数真正接入概率内核。
 *
 * 配置项：
 *  - probability.weight.rank / probability.weight.line   位次法、线差法权重
 *  - probability.threshold.bao / probability.threshold.wen 冲稳保阈值
 *  - recommend.limit.per.layer                           每档默认推荐数量
 *  - recommend.cache.ttl.seconds                         候选池缓存时间
 *
 * 缓存 30 秒，后台修改参数后最多 30 秒生效（单实例内存缓存，避免每次推荐查库）。
 */
@Service
public class ModelConfigService {

    private static final Logger log = LoggerFactory.getLogger(ModelConfigService.class);
    private static final long RELOAD_INTERVAL_MS = 30_000L;

    private final ConfigMapper configMapper;
    private volatile Settings cached;
    private volatile long loadedAt;

    public ModelConfigService(ConfigMapper configMapper) {
        this.configMapper = configMapper;
    }

    /**
     * 概率/推荐模型参数快照。
     */
    public record Settings(double weightRank, double weightLine,
                           double thresholdBao, double thresholdWen,
                           int defaultLimit, long cacheTtlMs, String aggregateStrategy, String dataVersion) {
        public String modelVersion() {
            return "v2/" + aggregateStrategy + "/" + weightRank + "+" + weightLine
                    + "/" + thresholdWen + "-" + thresholdBao;
        }

        public static Settings defaults() {
            return new Settings(ProbabilityModel.WEIGHT_RANK, ProbabilityModel.WEIGHT_LINE,
                    ProbabilityModel.THRESHOLD_BAO, ProbabilityModel.THRESHOLD_WEN,
                    6, 5 * 60 * 1000L, TargetAggregator.EASIEST, "未标记");
        }
    }

    public Settings settings() {
        long now = System.currentTimeMillis();
        Settings local = cached;
        if (local != null && now - loadedAt < RELOAD_INTERVAL_MS) {
            return local;
        }
        synchronized (this) {
            if (cached != null && System.currentTimeMillis() - loadedAt < RELOAD_INTERVAL_MS) {
                return cached;
            }
            cached = load();
            loadedAt = System.currentTimeMillis();
            return cached;
        }
    }

    private Settings load() {
        Map<String, String> values = new HashMap<>();
        try {
            List<Map<String, Object>> rows = configMapper.selectAll();
            for (Map<String, Object> row : rows) {
                Object key = row.get("configKey");
                Object value = row.get("configValue");
                if (key != null && value != null) {
                    values.put(String.valueOf(key), String.valueOf(value));
                }
            }
        } catch (Exception e) {
            log.warn("读取 sys_config 失败，概率/推荐参数使用默认值: {}", e.getMessage());
            return Settings.defaults();
        }
        Settings d = Settings.defaults();
        double weightRank = positiveDouble(values.get("probability.weight.rank"), d.weightRank());
        double weightLine = positiveDouble(values.get("probability.weight.line"), d.weightLine());
        double thresholdBao = threshold(values.get("probability.threshold.bao"), d.thresholdBao());
        double thresholdWen = threshold(values.get("probability.threshold.wen"), d.thresholdWen());
        if (weightRank + weightLine <= 0) {
            weightRank = d.weightRank();
            weightLine = d.weightLine();
        }
        if (thresholdWen <= 0 || thresholdBao <= thresholdWen || thresholdBao > 1) {
            thresholdBao = d.thresholdBao();
            thresholdWen = d.thresholdWen();
        }
        int limit = intValue(values.get("recommend.limit.per.layer"), d.defaultLimit(), 1, 30);
        long ttlSeconds = intValue(values.get("recommend.cache.ttl.seconds"),
                (int) (d.cacheTtlMs() / 1000), 60, 3600);
        String aggregateStrategy = TargetAggregator.normalize(values.get("model.aggregate.strategy"));
        String dataVersion = values.getOrDefault("data.version", "").trim();
        return new Settings(weightRank, weightLine, thresholdBao, thresholdWen, limit,
                ttlSeconds * 1000L, aggregateStrategy, dataVersion.isEmpty() ? "未标记" : dataVersion);
    }

    private double positiveDouble(String raw, double fallback) {
        try {
            double v = Double.parseDouble(raw == null ? "" : raw.trim());
            return v >= 0 && v <= 1 ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private double threshold(String raw, double fallback) {
        try {
            double v = Double.parseDouble(raw == null ? "" : raw.trim());
            return v > 0 && v <= 1 ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private int intValue(String raw, int fallback, int min, int max) {
        try {
            int v = Integer.parseInt(raw == null ? "" : raw.trim());
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) {
            return fallback;
        }
    }
}
