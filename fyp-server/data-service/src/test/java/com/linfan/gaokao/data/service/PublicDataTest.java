package com.linfan.gaokao.data.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.data.controller.CoverageController;
import com.linfan.gaokao.data.mapper.EnrollmentPlanMapper;
import com.linfan.gaokao.data.mapper.ScoreRankingMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PublicDataTest {
    @Test
    void coverageReportsOnlyUsableRankingMinimumForTheExactScope() throws Exception {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_UPPER=false");
        var cache = mock(PublicQueryCache.class);
        when(cache.get(anyString(), eq(PublicQueryCache.ROWS), any()))
                .thenAnswer(call -> call.getArgument(2, Supplier.class).get());
        try (var connection = ds.getConnection(); var sql = connection.createStatement()) {
            sql.execute("""
                CREATE TABLE dataset_coverage(province VARCHAR, exam_year INT, category VARCHAR,
                    dataset VARCHAR, status VARCHAR, source_note VARCHAR);
                CREATE TABLE score_ranking(province VARCHAR, exam_year INT, category VARCHAR,
                    score_value INT, cumulative_count INT);
                INSERT INTO dataset_coverage VALUES ('江苏',2025,'物理类','ranking','COMPLETE',NULL),
                    ('江苏',2025,'物理类','plan','COMPLETE',NULL),('江苏',2024,'物理类','ranking','PARTIAL',NULL);
                INSERT INTO score_ranking VALUES ('江苏',2025,'物理类',550,100),('江苏',2025,'物理类',463,200),
                    ('江苏',2025,'物理类',100,NULL),('江苏',2025,'历史类',400,300),('广东',2025,'物理类',50,400);
                """);
            var controller = new CoverageController(new JdbcTemplate(ds), cache);
            var rows = controller.coverage("江苏", null, "物理类").getData();
            assertEquals(3, rows.size());
            assertEquals("plan", rows.get(0).get("dataset"));
            assertNull(rows.get(0).get("rankingMinScore"));
            assertEquals(463, rows.get(1).get("rankingMinScore"));
            assertEquals(2024, rows.get(2).get("examYear"));
            assertNull(rows.get(2).get("rankingMinScore"));
        }
    }

    @Test
    void separateControlLinesRetainPlanTypesWithoutChangingScoreDifferences() throws Exception {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=true");
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), ds));
        config.addMapper(ScoreRankingMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession();
             var sql = session.getConnection().createStatement()) {
            sql.execute("""
                CREATE TABLE score_ranking(province VARCHAR, exam_year INT, category VARCHAR, batch VARCHAR,
                    control_line INT, score VARCHAR, score_value INT, segment_count INT, cumulative_count INT,
                    rank_range VARCHAR, historical_score VARCHAR);
                CREATE TABLE major_admission_score(province VARCHAR, category VARCHAR);
                CREATE TABLE official_control_line(province VARCHAR, exam_year INT, category VARCHAR, batch VARCHAR,
                    plan_type VARCHAR, control_line INT, source_url VARCHAR);
                INSERT INTO score_ranking VALUES ('新疆',2025,'文科',NULL,NULL,'451',451,2,8,'7-8',NULL),
                    ('广东',2025,'物理类','本科批',436,'450',450,1,9,'9',NULL);
                INSERT INTO official_control_line VALUES ('新疆',2025,'文科','本科一批','普通类',451,'xj'),
                    ('新疆',2025,'文科','本科一批','单列类',382,'xj'),('新疆',2025,'理科','本科一批','普通类',421,'xj'),
                    ('西藏',2026,'文科','本科一批','A类考生',330,'xz');
                """);
            var mapper = session.getMapper(ScoreRankingMapper.class);
            var lines = mapper.selectControlLines("新疆", 2025, "文科");
            assertEquals(2, lines.size());
            assertEquals("本科一批·普通类", lines.get(0).get("batch"));
            assertEquals("本科一批·单列类", lines.get(1).get("batch"));
            assertTrue(mapper.selectControlLineRows("新疆", 2025).isEmpty());
            assertEquals("本科批", mapper.selectControlLines("广东", 2025, "物理类").get(0).get("batch"));
            assertEquals(3, mapper.selectProvinceOptions().size());
            assertEquals(2, mapper.selectYearOptions().size());
            assertEquals(0, ((Number) mapper.selectCategoryOptions("西藏", 2026).get(0).get("count")).intValue());
            assertEquals(1, ((Number) mapper.selectCategoryOptions("新疆", 2025).get(0).get("count")).intValue());
            assertEquals(2, mapper.selectCategoryOptions("新疆", 2025).size());
            assertTrue(mapper.selectCategoryOptions("西藏", 2025).isEmpty());
            var service = new RankingService(mapper);
            assertEquals(0L, service.filterOptions("西藏", 2026).get("categories").get(0).getCount());
            assertThrows(BizException.class, () -> service.scoreToRank("西藏", 2026, "文科", 330));
            assertThrows(BizException.class, () -> service.rankToScore("西藏", 2026, "文科", 1));
            var score = service.scoreToRank("新疆", 2025, "文科", 451);
            assertEquals("451", score.get("score"));
            assertNull(score.get("batch"));
            assertFalse(score.containsValue("本科一批·普通类"));
        }
    }

    @Test
    void planDetailsFilterBothRecordsAndCountAndSupportSchoolSearch() {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=true");
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), ds));
        config.addMapper(EnrollmentPlanMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession();
             var statement = session.getConnection().createStatement()) {
            statement.execute("""
                CREATE TABLE enrollment_plan(id INT PRIMARY KEY, exam_year INT, province VARCHAR,
                    category VARCHAR, batch VARCHAR, school_name VARCHAR, school_code VARCHAR, major_name VARCHAR,
                    major_code VARCHAR, major_group VARCHAR, major_note VARCHAR, subject_requirement VARCHAR,
                    enroll_type VARCHAR, plan_count INT, duration_years VARCHAR, tuition INT);
                INSERT INTO enrollment_plan(id,exam_year,province,category,batch,school_name,major_name,subject_requirement)
                    VALUES (2,2025,'北京','综合','本科批','甲大学','经济学','不限'),
                           (1,2025,'北京','综合','本科批','甲大学','经济学','物理'),
                           (3,2025,'广东','物理类','本科批','乙大学','经济学','物理');
                """);
            var service = new MajorService(session.getMapper(EnrollmentPlanMapper.class));
            var result = service.plans("经济学", null, null, null, "北京", 2025, "综合", "本科批", "物理", 1, 20);
            assertEquals(1, result.getTotal());
            assertEquals(1, result.getRecords().get(0).get("id"));
            var school = service.plans(null, "经济", "甲大学", null, "北京", 2025, null, null, null, 2, 1);
            assertEquals(2, school.getTotal());
            assertEquals(2, school.getRecords().get(0).get("id"));
            assertThrows(BizException.class,
                    () -> service.plans(null, null, null, null, null, null, null, null, null, 1, 10));
        } catch (java.sql.SQLException ex) {
            throw new AssertionError(ex);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void cacheKeysSeparateVersionsAndFiltersAndRedisFailureFallsBack() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(String.class))).thenReturn("a","a","a","b");
        var redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        Map<String, String> records = new HashMap<>();
        when(values.get(anyString())).thenAnswer(i -> records.get(i.getArgument(0, String.class)));
        doAnswer(i -> records.put(i.getArgument(0), i.getArgument(1)))
                .when(values).set(anyString(), anyString(), any(Duration.class));
        var cache = new PublicQueryCache(redis, jdbc, new ObjectMapper());
        var loads = new AtomicInteger();
        Supplier<Map<String, Object>> loader = () -> Map.of("count", loads.incrementAndGet());
        assertEquals(1, cache.get("test", PublicQueryCache.ROW, loader, "广东").get("count"));
        assertEquals(1, cache.get("test", PublicQueryCache.ROW, loader, "广东").get("count"));
        assertEquals(2, cache.get("test", PublicQueryCache.ROW, loader, "北京").get("count"));
        assertEquals(3, cache.get("test", PublicQueryCache.ROW, loader, "广东").get("count"));
        when(values.get(anyString())).thenThrow(new IllegalStateException("offline"));
        assertEquals(4, cache.get("test", PublicQueryCache.ROW, loader, "广东").get("count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisWriteFailureDoesNotRepeatDatabaseQueryOrSwallowBusinessErrors() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(String.class))).thenReturn("db:version");
        var redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        doThrow(new IllegalStateException("offline")).when(values)
                .set(anyString(), anyString(), any(Duration.class));
        var cache = new PublicQueryCache(redis, jdbc, new ObjectMapper());
        var loads = new AtomicInteger();
        var result = cache.get("test", PublicQueryCache.ROW, () -> Map.of("n", loads.incrementAndGet()));
        assertEquals(1, result.get("n"));
        assertEquals(1, loads.get());
        assertThrows(BizException.class,
                () -> cache.get("test", PublicQueryCache.ROW, () -> { throw new BizException("业务异常"); }));
    }
}
