package com.linfan.gaokao.data.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.data.mapper.EnrollmentPlanMapper;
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
