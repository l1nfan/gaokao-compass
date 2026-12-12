package com.linfan.gaokao.analysis.service;

import com.linfan.gaokao.common.BizException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AdminDataServiceTest {
    JdbcTemplate db;
    AdminDataService service;

    @BeforeEach
    void setUp() {
        var dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        db = new JdbcTemplate(dataSource);
        service = new AdminDataService(dataSource, new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
        db.execute("""
            CREATE TABLE sys_config(config_key VARCHAR(64) PRIMARY KEY, config_value VARCHAR(255),
                description VARCHAR(255), updated_at TIMESTAMP, CHECK (config_value <> 'simulate-failure'));
            INSERT INTO sys_config(config_key, config_value) VALUES
              ('probability.weight.rank','0.6'), ('probability.weight.line','0.4'),
              ('probability.threshold.bao','0.7'), ('probability.threshold.wen','0.35'),
              ('recommend.limit.per.layer','6'), ('recommend.cache.ttl.seconds','300'),
              ('model.aggregate.strategy','EASIEST'), ('data.dedup.enabled','true'),
              ('system.notice','hello'), ('data.version','original');
            """);
    }

    @AfterEach
    void close() {
        service.shutdown();
        db.execute("SHUTDOWN");
    }

    @Test
    void configValidationUsesCombinedSnapshotAndRejectsStaleWriters() {
        var original = service.configs();
        assertEquals(9, original.size());
        String version = (String) original.get(0).get("version");
        var wen = Map.of("configKey", "probability.threshold.wen", "configValue", "0.8", "version", version);
        var bao = Map.of("configKey", "probability.threshold.bao", "configValue", "0.9", "version", version);
        assertThrows(BizException.class, () -> service.updateConfigs(List.of(wen)));
        assertThrows(BizException.class, () -> service.updateConfigs(List.of(bao, bao)));
        assertThrows(BizException.class, () -> service.updateConfigs(List.of(
                Map.of("configKey", "data.version", "configValue", "fake"))));
        assertThrows(BizException.class, () -> service.updateConfigs(List.of(
                Map.of("configKey", "probability.weight.line", "configValue", "NaN"))));
        assertEquals(original, service.configs());
        var updated = service.updateConfigs(List.of(wen, bao));
        assertNotEquals(version, updated.get(0).get("version"));
        assertThrows(BizException.class, () -> service.updateConfigs(List.of(bao)));
    }

    @Test
    void secondWriteFailureRollsBackFirst() {
        var original = service.configs();
        assertThrows(DataAccessException.class, () -> service.updateConfigs(List.of(
                Map.of("configKey", "recommend.limit.per.layer", "configValue", "7"),
                Map.of("configKey", "system.notice", "configValue", "simulate-failure"))));
        assertEquals(original, service.configs());
    }

    @Test
    @SuppressWarnings("unchecked")
    void partialSchoolDataAndMissingPlansAreNotDrawnAsProvinceTotals() {
        db.execute("""
            CREATE TABLE dataset_coverage(province VARCHAR, exam_year INT, category VARCHAR,
                dataset VARCHAR, status VARCHAR, source_note VARCHAR);
            INSERT INTO dataset_coverage VALUES ('广东',2026,'物理类','major_score','PARTIAL','仅部分高校'),
                ('广东',2025,'理科','major_score','PARTIAL','不同科类');
            CREATE TABLE enrollment_plan(exam_year INT, province VARCHAR, category VARCHAR,
                school_name VARCHAR, plan_count INT);
            INSERT INTO enrollment_plan VALUES (2025,'广东','物理类','甲',30), (2025,'广东','理科','乙',40);
            CREATE TABLE major_admission_score(exam_year INT, province VARCHAR, category VARCHAR,
                school_name VARCHAR, min_score INT, min_rank INT, major_note VARCHAR);
            INSERT INTO major_admission_score VALUES (2025,'广东','物理类','甲',590,20000,NULL),
               (2025,'广东','物理类','甲',510,99999,'专业投档口径'),
               (2026,'广东','物理类','甲',610,9000,NULL), (2025,'广东','理科','乙',500,90000,NULL);
            CREATE TABLE score_ranking(exam_year INT, province VARCHAR, category VARCHAR, batch VARCHAR, control_line INT);
            INSERT INTO score_ranking VALUES (2026,'广东','物理类','本科批',425);
            """);
        var result = service.trend("广东", "物理类");
        var years = (List<Map<String, Object>>) result.get("years");
        assertEquals(2025, result.get("latestYear"));
        assertEquals(List.of("物理类"), result.get("categoriesUsed"));
        assertEquals(30, ((Number) years.get(0).get("planTotal")).intValue());
        assertEquals("MISSING", years.get(1).get("planStatus"));
        assertEquals(590, ((Number) years.get(0).get("avgScore")).intValue());
        assertNull(years.get(1).get("avgScore"));
        assertNull(years.get(1).get("planTotal"));
        assertEquals("PARTIAL", years.get(1).get("scoreStatus"));
        assertEquals("仅部分高校", years.get(1).get("scoreNote"));
        assertEquals(425, years.get(1).get("controlLine"));
    }
}
