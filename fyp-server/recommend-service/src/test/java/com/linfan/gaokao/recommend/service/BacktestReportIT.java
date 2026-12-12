package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.recommend.mapper.ConfigMapper;
import com.linfan.gaokao.recommend.mapper.ProbabilityDataMapper;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 在已导入数据的本机隔离库审计普通类达线样本。只读事务，不启动 Web、Redis 或 Nacos。
 * 设置 FYP_AUDIT_DB 及 MYSQL_USER / MYSQL_PASSWORD / MYSQL_PORT 后，在项目根运行
 * mvn -f fyp-server/pom.xml -pl recommend-service -am test "-Dtest=BacktestReportIT" "-Dsurefire.failIfNoSpecifiedTests=false"
 * 可加 -Daudit.province=广东 或 -Daudit.year=2026。本模块 target 下分别输出原报告、共同样本对照与校准分箱。
 */
@EnabledIfEnvironmentVariable(named = "FYP_AUDIT_DB", matches = "fyp_[a-zA-Z0-9_]+")
class BacktestReportIT {
    record Scope(String province, int year, String category) {}

    @Test
    void reportCoverageAndCutoffMetrics() throws Exception {
        var env = System.getenv();
        int port = Integer.parseInt(env.getOrDefault("MYSQL_PORT", "3306"));
        String url = "jdbc:mysql://127.0.0.1:" + port + "/" + env.get("FYP_AUDIT_DB")
                + "?characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
        try (var connection = DriverManager.getConnection(url, env.get("MYSQL_USER"), env.get("MYSQL_PASSWORD"))) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            var scopes = new ArrayList<Scope>();
            try (var statement = connection.createStatement()) {
                try (var result = statement.executeQuery("SELECT @@session.transaction_read_only")) {
                    assertThat(result.next() && result.getBoolean(1)).isTrue();
                }
                try (var result = statement.executeQuery("""
                        SELECT DISTINCT province, exam_year, category FROM enrollment_plan
                        WHERE exam_year = 2025 AND category IN ('理科','文科','综合','物理类','历史类')
                        UNION SELECT '广东', 2026, '物理类'
                        UNION SELECT '广东', 2026, '历史类'
                        ORDER BY province, exam_year, category
                        """)) {
                    while (result.next()) {
                        var scope = new Scope(result.getString(1), result.getInt(2), result.getString(3));
                        if (scope.province().equals(System.getProperty("audit.province", scope.province()))
                                && scope.year() == Integer.getInteger("audit.year", scope.year())) scopes.add(scope);
                    }
                }
            }
            assertThat(scopes).isNotEmpty();
            var config = new Configuration();
            config.setLocalCacheScope(LocalCacheScope.STATEMENT);
            config.addMapper(ProbabilityDataMapper.class);
            config.addMapper(ConfigMapper.class);
            try (var session = new SqlSessionFactoryBuilder().build(config).openSession(connection)) {
                var mapper = session.getMapper(ProbabilityDataMapper.class);
                var model = new ModelConfigService(session.getMapper(ConfigMapper.class));
                var rows = new ArrayList<String>();
                rows.add("province\tyear\tcategory\tcoverage\treferenceOnly\ttargets\teligibleHistory\tmapped"
                        + "\tactualMatch\tsampled\tpredictions\tschools\talignedDirections\taccuracy\tauc\tbrier\tbaseline"
                        + "\tcorrect\tbaselineCorrect\tsampleId\tmodelVersion\tversion");
                var comparison = new ArrayList<String>();
                var calibration = new ArrayList<String>();
                comparison.add("province\tyear\tcategory\tsampleId\tmodel\ttotal\tsize\tcoverage\ttargets\tschools\tpositives"
                        + "\tmissingRanking\tinvalidCutoff\toutOfRange\tinvalidRank\tmissingLine\tcorrect\taccuracy"
                        + "\tprecision\trecall\tf1\tauc\tbrier\tece\tolderBaselineTargets\tmodelVersion\tversion\twarnings");
                calibration.add("province\tyear\tcategory\tsampleId\tmodel\trange\tcount\tpositives\tavgProbability"
                        + "\tcutoffPassRate\tgap\tsmallSample");
                for (var scope : scopes) rows.add(report(scope, mapper, model, comparison, calibration));
                var output = Path.of(System.getProperty("fyp.output", "target"));
                Files.createDirectories(output);
                Files.write(output.resolve("backtest-report.tsv"), rows);
                Files.write(output.resolve("backtest-comparison.tsv"), comparison);
                Files.write(output.resolve("backtest-calibration.tsv"), calibration);
                System.out.println("AUDIT " + scopes.size() + " scopes. " + output.toAbsolutePath());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private String report(Scope scope, ProbabilityDataMapper mapper, ModelConfigService model,
                          List<String> comparison, List<String> calibration) {
        var ranks = new RankConverter(mapper);
        var probability = new ProbabilityService(mapper, ranks, new LineDiffCalculator(mapper), model);
        var catalog = probability.catalog(scope.province(), scope.year(), scope.category(), model.settings());
        long eligible = catalog.targets().stream().filter(t -> t.model() != null
                && !Eligibility.restricted(t.group().program().project())).count();
        long mapped = catalog.targets().stream().filter(t -> t.row().containsKey("mappedSources")).count();
        var cells = new ArrayList<>(List.of(scope.province(), String.valueOf(scope.year()), scope.category(),
                catalog.coverage, String.valueOf(catalog.referenceOnly), String.valueOf(catalog.targets().size()),
                String.valueOf(eligible), String.valueOf(mapped)));
        try {
            var result = new BacktestService(mapper, ranks, probability)
                    .run(scope.province(), scope.category(), scope.year(), 300);
            var metrics = (Map<String, Map<String, Object>>) result.get("metrics");
            appendExperiment(result, comparison, calibration);
            for (String key : List.of("totalTargetsWithHistory", "sampledTargets", "totalPredictions",
                    "sampledSchools", "alignedDirectionRows"))
                cells.add(result.get(key).toString());
            for (String key : List.of("accuracy", "auc", "brier")) cells.add(Objects.toString(metrics.get("combined").get(key), "-"));
            cells.add(metrics.get("baselineLastYear").get("accuracy").toString());
            var combined = metrics.get("combined");
            cells.add(String.valueOf((int) combined.get("tp") + (int) combined.get("tn")));
            cells.add(metrics.get("baselineLastYear").get("correct").toString());
            cells.add(result.get("sampleId").toString());
            assertThat((int) result.get("totalPredictions")).isEqualTo((int) result.get("sampledTargets") * 9);
        } catch (BizException e) {
            if (!e.getMessage().contains("没有足够的可比记录")) throw e;
            cells.addAll(List.of("0", "0", "0", "0", "0", "-", "-", "-", "-", "0", "0", "-"));
        }
        cells.add(model.settings().modelVersion());
        cells.add(model.settings().dataVersion());
        return String.join("\t", cells);
    }

    @SuppressWarnings("unchecked")
    static void appendExperiment(Map<String, Object> result, List<String> comparison, List<String> calibration) {
        var common = (Map<String, Object>) result.get("comparison");
        var excluded = (Map<String, Integer>) common.get("excluded");
        var models = (Map<String, Map<String, Object>>) common.get("metrics");
        int n = (int) common.get("size");
        assertThat(excluded.values().stream().mapToInt(Integer::intValue).sum() + n)
                .isEqualTo(result.get("totalPredictions"));
        for (var entry : models.entrySet()) {
            var row = entry.getValue();
            assertThat(row.get("size")).isEqualTo(n);
            String prefix = tsv(result.get("province"), result.get("targetYear"), result.get("category"),
                    common.get("sampleId"), entry.getKey());
            comparison.add(tsv(prefix, result.get("totalPredictions"), n, common.get("coverage"),
                    common.get("targets"), common.get("schools"), common.get("positives"),
                    excluded.get("missingRanking"), excluded.get("invalidCutoff"), excluded.get("outOfRange"),
                    excluded.get("invalidRank"), excluded.get("missingLine"), row.get("correct"), row.get("accuracy"),
                    row.get("precision"), row.get("recall"), row.get("f1"), row.get("auc"), row.get("brier"),
                    row.get("ece"), common.get("olderBaselineTargets"), result.get("modelVersion"),
                    result.get("dataVersion"), String.join(" ", (List<String>) common.get("warnings"))));
            if (Boolean.TRUE.equals(row.get("hardClassifier"))) continue;
            var bins = (List<Map<String, Object>>) row.get("calibration");
            assertThat(bins.stream().mapToInt(bin -> (int) bin.get("count")).sum()).isEqualTo(n);
            for (var bin : bins) {
                calibration.add(tsv(prefix, bin.get("range"), bin.get("count"), bin.get("positives"),
                        bin.get("avgProbability"), bin.get("cutoffPassRate"), bin.get("gap"), bin.get("smallSample")));
            }
        }
    }

    private static String tsv(Object... values) {
        return Stream.of(values).map(v -> Objects.toString(v, "-")).collect(Collectors.joining("\t"));
    }
}
