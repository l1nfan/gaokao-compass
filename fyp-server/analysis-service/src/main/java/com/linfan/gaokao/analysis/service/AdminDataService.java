package com.linfan.gaokao.analysis.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.CategoryMapping;
import jakarta.annotation.PreDestroy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 管理后台-数据统计/参数配置/数据维护服务（模块10）。
 *
 * 性能优化：
 *  1) 各表 COUNT(*) 等查询并发执行（连接池配合）；
 *  2) 统计/趋势结果做短 TTL 缓存，避免每次进后台都全表扫描；
 *  3) 科类选项按省份动态返回，避免前端选到该省不存在的科类。
 */
@Service
public class AdminDataService {

    private static final long STATS_TTL_MS = 60_000L;
    private static final long TREND_TTL_MS = 120_000L;
    private static final long OPTIONS_TTL_MS = 300_000L;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ExecutorService executor = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "admin-data");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, CachedValue> cache = new ConcurrentHashMap<>();
    /** 避免本实例重复执行耗时的招生计划聚合。 */
    private final AtomicBoolean refreshingMajorStats = new AtomicBoolean(false);

    private record CachedValue(Object value, long timestamp) {
    }

    public AdminDataService(DataSource dataSource, TransactionTemplate transactions) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.transactions = transactions;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    /**
     * 数据总览：各表行数与覆盖范围（并发查询 + 60s 缓存）。
     */
    public Map<String, Object> stats() {
        String cacheKey = "stats|" + configValue("data.version");
        Map<String, Object> cached = getCache(cacheKey, STATS_TTL_MS);
        if (cached != null) {
            return cached;
        }
        String[] tables = {"university", "school_admission_score", "major_admission_score",
                "enrollment_plan", "score_ranking", "major_stats", "sys_user", "volunteer_plan", "volunteer_item"};
        Map<String, CompletableFuture<Long>> tableFutures = new LinkedHashMap<>();
        for (String table : tables) {
            tableFutures.put(table, CompletableFuture.supplyAsync(() -> count(table), executor));
        }
        CompletableFuture<Long> provinces = CompletableFuture.supplyAsync(
                () -> queryLong("SELECT COUNT(DISTINCT province) FROM major_admission_score"), executor);
        CompletableFuture<Long> years = CompletableFuture.supplyAsync(
                () -> queryLong("SELECT COUNT(DISTINCT exam_year) FROM major_admission_score"), executor);
        CompletableFuture<Long> schools = CompletableFuture.supplyAsync(
                () -> queryLong("SELECT COUNT(DISTINCT school_name) FROM major_admission_score"), executor);
        CompletableFuture<Long> majors = CompletableFuture.supplyAsync(
                () -> queryLong("SELECT COUNT(DISTINCT major_name) FROM major_admission_score"), executor);
        CompletableFuture<Long> rankingProvinces = CompletableFuture.supplyAsync(
                () -> queryLong("SELECT COUNT(DISTINCT province) FROM score_ranking"), executor);
        CompletableFuture<Object> refreshedAt = CompletableFuture.supplyAsync(
                () -> queryOne("SELECT MAX(updated_at) FROM major_stats"), executor);

        Map<String, Object> tablesResult = new LinkedHashMap<>();
        tableFutures.forEach((name, future) -> tablesResult.put(name, future.join()));
        Map<String, Object> coverage = new LinkedHashMap<>();
        coverage.put("provinces", provinces.join());
        coverage.put("years", years.join());
        coverage.put("schools", schools.join());
        coverage.put("majors", majors.join());
        coverage.put("rankingProvinces", rankingProvinces.join());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tables", tablesResult);
        result.put("coverage", coverage);
        result.put("dedupEnabled", "true".equals(configValue("data.dedup.enabled")));
        result.put("refreshedAt", refreshedAt.join());
        result.put("cacheTtlSeconds", STATS_TTL_MS / 1000);
        putCache(cacheKey, result);
        return result;
    }

    /**
     * 录取趋势：招生计划数、平均录取分/位次、本科批次控制线、热门院校（并发查询 + 120s 缓存）。
     */
    public Map<String, Object> trend(String province, String category) {
        if (!StringUtils.hasText(province) || !StringUtils.hasText(category)) {
            throw new BizException("请选择省份与科类");
        }
        String p = province.trim();
        String c = category.trim();
        // 同一来源同一年有精确科类时，不把新旧科类相加。
        List<String> categories = CategoryMapping.withAliases(c);
        String categoryIn = String.join(",", java.util.Collections.nCopies(categories.size(), "?"));
        Object[] categoryArgs = buildCategoryArgs(p, categories);
        String cacheKey = "trend|" + p + "|" + c + "|" + configValue("data.version");
        Map<String, Object> cached = getCache(cacheKey, TREND_TTL_MS);
        if (cached != null) {
            return cached;
        }
        CompletableFuture<List<Map<String, Object>>> planFuture = CompletableFuture.supplyAsync(
                () -> jdbc.queryForList("SELECT exam_year AS examYear, category, SUM(plan_count) AS planTotal "
                        + "FROM enrollment_plan WHERE province = ? AND category IN (" + categoryIn + ") "
                        + "GROUP BY exam_year, category", categoryArgs), executor);
        CompletableFuture<List<Map<String, Object>>> scoreFuture = CompletableFuture.supplyAsync(
                () -> jdbc.queryForList("SELECT exam_year AS examYear, category, "
                        + "ROUND(AVG(CASE WHEN major_note LIKE '%专业投档口径%' THEN NULL ELSE min_score END)) AS avgScore, "
                        + "ROUND(AVG(CASE WHEN major_note LIKE '%专业投档口径%' THEN NULL ELSE min_rank END)) AS avgRank, COUNT(*) AS recordCount, "
                        + "COUNT(DISTINCT school_name) AS schoolCount "
                        + "FROM major_admission_score WHERE province = ? AND category IN (" + categoryIn + ") "
                        + "GROUP BY exam_year, category", categoryArgs), executor);
        CompletableFuture<List<Map<String, Object>>> lineFuture = CompletableFuture.supplyAsync(
                () -> jdbc.queryForList("SELECT exam_year AS examYear, category, MAX(control_line) AS controlLine "
                        + "FROM score_ranking WHERE province = ? AND category IN (" + categoryIn + ") "
                        + "AND batch LIKE '%本科%' AND control_line IS NOT NULL GROUP BY exam_year, category", categoryArgs), executor);
        Map<Integer, Map<String, Object>> byYear = new TreeMap<>();
        var coverage = new LinkedHashMap<Source, Map<String, Object>>();
        var categoriesUsed = new LinkedHashSet<String>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT exam_year AS examYear, category, dataset, status, source_note AS sourceNote "
                        + "FROM dataset_coverage WHERE province = ? AND category IN (" + categoryIn + ") "
                        + "AND dataset IN ('plan', 'major_score')", categoryArgs)) {
            coverage.put(new Source(row.get("dataset"), row.get("examYear"), row.get("category")), row);
        }
        Integer latestYear = null;
        String latestCategory = null;
        for (Map<String, Object> row : preferredRows(planFuture.join(), c)) {
            Map<String, Object> item = yearItem(byYear, row.get("examYear"));
            categoriesUsed.add((String) row.get("category"));
            addCoverage(item, row, "plan", coverage);
            if (!"PARTIAL".equals(item.get("planStatus")) && row.get("planTotal") != null) {
                item.put("planTotal", row.get("planTotal"));
                int year = (int) item.get("examYear");
                if (latestYear == null || year > latestYear) {
                    latestYear = year;
                    latestCategory = (String) row.get("category");
                }
            }
        }
        for (Map<String, Object> row : preferredRows(scoreFuture.join(), c)) {
            Map<String, Object> item = yearItem(byYear, row.get("examYear"));
            categoriesUsed.add((String) row.get("category"));
            addCoverage(item, row, "major_score", coverage);
            if (!"PARTIAL".equals(item.get("scoreStatus"))) {
                item.put("avgScore", row.get("avgScore"));
                item.put("avgRank", row.get("avgRank"));
            }
            item.put("schoolCount", row.get("schoolCount"));
            item.put("recordCount", row.get("recordCount"));
        }
        for (Map<String, Object> row : preferredRows(lineFuture.join(), c)) {
            categoriesUsed.add((String) row.get("category"));
            Map<String, Object> item = yearItem(byYear, row.get("examYear"));
            item.put("controlLine", row.get("controlLine"));
        }
        List<Map<String, Object>> topSchools = new ArrayList<>();
        if (latestYear != null) {
            topSchools = jdbc.queryForList(
                    "SELECT school_name AS schoolName, SUM(plan_count) AS planTotal FROM enrollment_plan "
                            + "WHERE province = ? AND category = ? AND exam_year = ? "
                            + "GROUP BY school_name ORDER BY planTotal DESC, school_name ASC LIMIT 10",
                    p, latestCategory, latestYear);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("province", p);
        result.put("category", c);
        result.put("categoriesUsed", List.copyOf(categoriesUsed));
        if (categories.size() > 1 && categoriesUsed.contains(categories.get(1))) {
            result.put("historyMappingNote", CategoryMapping.mappingNote(c));
        }
        result.put("latestYear", latestYear);
        result.put("years", new ArrayList<>(byYear.values()));
        result.put("topSchools", topSchools);
        putCache(cacheKey, result);
        return result;
    }

    /**
     * 趋势筛选器选项：某省实际存在的科类、年份与可选省份（避免前端选到无数据组合）。
     */
    public Map<String, Object> trendOptions(String province) {
        String p = StringUtils.hasText(province) ? province.trim() : "";
        String cacheKey = "trend-options|" + p + "|" + configValue("data.version");
        Map<String, Object> cached = getCache(cacheKey, OPTIONS_TTL_MS);
        if (cached != null) {
            return cached;
        }
        List<Map<String, Object>> categories = new ArrayList<>();
        List<Map<String, Object>> years = new ArrayList<>();
        if (!p.isEmpty()) {
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT category AS value, COUNT(*) AS recordCount, MIN(exam_year) AS minYear, "
                            + "MAX(exam_year) AS maxYear FROM major_admission_score "
                            + "WHERE province = ? AND min_rank IS NOT NULL GROUP BY category ORDER BY category", p)) {
                categories.add(row);
            }
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT DISTINCT exam_year AS value FROM major_admission_score "
                            + "WHERE province = ? ORDER BY exam_year DESC", p)) {
                years.add(row);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("province", p);
        result.put("categories", categories);
        result.put("years", years);
        result.put("provinces", jdbc.queryForList(
                "SELECT DISTINCT province AS value FROM major_admission_score ORDER BY province"));
        putCache(cacheKey, result);
        return result;
    }

    /**
     * 重建专业聚合统计表 major_stats（数据导入/去重后使用）。
     */
    public Map<String, Object> refreshMajorStats() {
        if (!refreshingMajorStats.compareAndSet(false, true)) {
            throw new BizException("major_stats 正在重建，请稍后再试");
        }
        long start = System.currentTimeMillis();
        try {
            // MySQL 的 DDL 会隐式提交。先兼容尚未建表的库，后续只用事务性 DML。
            jdbc.execute("""
                    CREATE TABLE IF NOT EXISTS major_stats (
                        major_name   VARCHAR(128) NOT NULL COMMENT '专业名称',
                        school_count INT UNSIGNED NOT NULL COMMENT '开设院校数（全局去重）',
                        plan_total   BIGINT UNSIGNED NOT NULL COMMENT '招生计划总数',
                        avg_tuition  INT UNSIGNED DEFAULT NULL COMMENT '平均学费(元/年)',
                        updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                        PRIMARY KEY (major_name),
                        KEY idx_school_count (school_count),
                        KEY idx_plan_total (plan_total)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专业聚合统计（派生表）'
                    """);
            Integer rows = transactions.execute(status -> {
                jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key='data.version' FOR UPDATE",
                        String.class);
                jdbc.update("DELETE FROM major_stats");
                int count = jdbc.update("""
                        INSERT INTO major_stats (major_name, school_count, plan_total, avg_tuition)
                        SELECT major_name, COUNT(DISTINCT school_name), COALESCE(SUM(plan_count), 0), ROUND(AVG(tuition))
                        FROM enrollment_plan FORCE INDEX(PRIMARY) GROUP BY major_name
                        """);
                if (count == 0) {
                    throw new BizException("招生计划为空，已取消重建");
                }
                jdbc.update("UPDATE sys_config SET config_value = ? WHERE config_key='data.version'",
                        UUID.randomUUID().toString());
                return count;
            });
            cache.clear();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("rows", rows);
            result.put("elapsedMs", System.currentTimeMillis() - start);
            result.put("refreshedAt", LocalDateTime.now());
            result.put("message", "major_stats 已重建，专业检索与无条件查询将使用最新聚合数据");
            return result;
        } finally {
            refreshingMajorStats.set(false);
        }
    }

    private record Source(Object dataset, Object year, Object category) {}

    private static void addCoverage(Map<String, Object> destination, Map<String, Object> row, String dataset,
                                    Map<Source, Map<String, Object>> coverage) {
        var key = new Source(dataset, row.get("examYear"), row.get("category"));
        var metadata = coverage.getOrDefault(key, Map.of());
        String prefix = "plan".equals(dataset) ? "plan" : "score";
        destination.put(prefix + "Category", row.get("category"));
        destination.put(prefix + "Status", metadata.getOrDefault("status", "UNKNOWN"));
        destination.put(prefix + "Note", metadata.get("sourceNote"));
    }

    private static List<Map<String, Object>> preferredRows(List<Map<String, Object>> rows, String category) {
        Map<Object, Map<String, Object>> selected = new LinkedHashMap<>();
        for (var row : rows) {
            selected.merge(row.get("examYear"), row, (first, next) ->
                    category.equals(next.get("category")) ? next : first);
        }
        return List.copyOf(selected.values());
    }

    /**
     * 趋势查询参数：第一个为省份，其余为科类别名。
     */
    private Object[] buildCategoryArgs(String province, List<String> categories) {
        Object[] args = new Object[categories.size() + 1];
        args[0] = province;
        for (int i = 0; i < categories.size(); i++) {
            args[i + 1] = categories.get(i);
        }
        return args;
    }


    /**
     * 数据导入状态：各表行数与刷新时间。
     */
    public Map<String, Object> importStatus() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enrollmentPlan", count("enrollment_plan"));
        result.put("schoolScore", count("school_admission_score"));
        result.put("majorScore", count("major_admission_score"));
        result.put("scoreRanking", count("score_ranking"));
        result.put("university", count("university"));
        result.put("majorStats", count("major_stats"));
        result.put("majorStatsUpdatedAt", queryOne("SELECT MAX(updated_at) FROM major_stats"));
        result.put("dedupEnabled", "true".equals(configValue("data.dedup.enabled")));
        result.put("dataVersion", configValue("data.version"));
        result.put("imports", jdbc.queryForList("""
                SELECT dataset,source_url AS sourceUrl, source_sha256 AS sha256, row_count AS rowCount,
                       note, imported_at AS importedAt FROM data_import_log ORDER BY id DESC LIMIT 50
                """));
        result.put("note", "来源核对按实际入库范围统计。未核验的范围不能据此推断为完整招生目录。");
        return result;
    }

    public List<Map<String, Object>> batchCoverage(String province, int year) {
        if (!StringUtils.hasText(province) || province.length() > 16 || year < 2000 || year > 2100) {
            throw new BizException("请核对省份和年份");
        }
        String p = province.trim();
        return jdbc.queryForList("""
                SELECT x.category, x.batch, x.dataset, x.n AS recordCount, x.incomplete,
                       COALESCE(c.status,'UNKNOWN') AS scopeStatus, c.source_note AS note,
                       c.updated_at AS updatedAt
                FROM (
                  SELECT category, batch, 'plan' dataset, COUNT(*) n, SUM(plan_count IS NULL) incomplete
                    FROM enrollment_plan WHERE province=? AND exam_year=? GROUP BY category,batch
                  UNION ALL
                  SELECT category, batch, 'school_score', COUNT(*),
                         SUM(COALESCE(filed_count,1)>0 AND (min_score IS NULL OR min_rank IS NULL))
                    FROM school_admission_score WHERE province=? AND exam_year=? GROUP BY category,batch
                  UNION ALL
                  SELECT category, batch, 'major_score', COUNT(*), SUM(min_score IS NULL OR min_rank IS NULL)
                    FROM major_admission_score WHERE province=? AND exam_year=? GROUP BY category,batch
                  UNION ALL
                  SELECT category, COALESCE(batch,'未分批次'), 'ranking', COUNT(*), SUM(control_line IS NULL)
                    FROM score_ranking WHERE province=? AND exam_year=? GROUP BY category,batch
                  UNION ALL
                  SELECT category, batch, 'control_line', COUNT(*), 0 FROM official_control_line
                    WHERE province=? AND exam_year=? GROUP BY category,batch
                ) x LEFT JOIN dataset_coverage c ON c.province=? AND c.exam_year=?
                     AND c.category=x.category AND c.dataset=x.dataset
                ORDER BY x.category, x.batch, x.dataset
                """, p, year, p, year, p, year, p, year, p, year, p, year);
    }

    public Map<String, Object> publicNotice() {
        return jdbc.queryForMap("SELECT config_value AS notice, updated_at AS updatedAt "
                + "FROM sys_config WHERE config_key='system.notice'");
    }

    public List<Map<String, Object>> configs() {
        return readConfigs(false);
    }

    private List<Map<String, Object>> readConfigs(boolean lock) {
        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT config_key AS configKey, config_value AS configValue, description, updated_at AS updatedAt
                FROM sys_config WHERE config_key <> 'data.version' ORDER BY config_key
                """ + (lock ? " FOR UPDATE" : ""));
        String version = ConfigPolicy.version(items);
        items.forEach(item -> item.put("version", version));
        return items;
    }

    /** 先锁定当前参数，合并并验证整组新值，再一次提交。 */
    public List<Map<String, Object>> updateConfigs(List<Map<String, String>> items) {
        List<Map<String, Object>> result = transactions.execute(status -> {
            var changes = ConfigPolicy.validate(readConfigs(true), items);
            changes.forEach((key, value) ->
                    jdbc.update("UPDATE sys_config SET config_value = ? WHERE config_key = ?", value, key));
            return readConfigs(false);
        });
        cache.clear();
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getCache(String key, long ttlMs) {
        CachedValue cached = cache.get(key);
        if (cached != null && System.currentTimeMillis() - cached.timestamp() < ttlMs) {
            return (Map<String, Object>) cached.value();
        }
        return null;
    }

    private void putCache(String key, Object value) {
        if (cache.size() >= 512) {
            cache.clear();
        }
        cache.put(key, new CachedValue(value, System.currentTimeMillis()));
    }

    private Map<String, Object> yearItem(Map<Integer, Map<String, Object>> byYear, Object yearValue) {
        Integer year = yearValue == null ? null : ((Number) yearValue).intValue();
        if (year == null) {
            year = 0;
        }
        return byYear.computeIfAbsent(year, y -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("examYear", y);
            item.put("planTotal", null);
            item.put("planStatus", "MISSING");
            item.put("scoreStatus", "MISSING");
            item.put("schoolCount", 0);
            item.put("avgScore", null);
            item.put("avgRank", null);
            item.put("recordCount", 0);
            item.put("controlLine", null);
            return item;
        });
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
    }

    private long queryLong(String sql) {
        Long value = jdbc.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }

    private Object queryOne(String sql) {
        try {
            return jdbc.queryForObject(sql, Object.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String configValue(String key) {
        try {
            return jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key = ?",
                    String.class, key);
        } catch (Exception e) {
            return null;
        }
    }
}
