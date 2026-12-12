package com.linfan.gaokao.data.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.data.dto.OptionVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 只缓存公开的查询结果。数据版本随导入事务提交，避免需要跨实例清缓存。
 * 固定反序列化类型，禁止从缓存值动态加载类。
 */
@Component
public class PublicQueryCache {
    public static final TypeReference<Map<String, List<OptionVO>>> FILTERS = new TypeReference<>() {};
    public static final TypeReference<PageResult<Map<String, Object>>> PAGE = new TypeReference<>() {};
    public static final TypeReference<List<Map<String, Object>>> ROWS = new TypeReference<>() {};
    public static final TypeReference<Map<String, Object>> ROW = new TypeReference<>() {};

    private static final Logger log = LoggerFactory.getLogger(PublicQueryCache.class);
    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private volatile long retryAfter;

    public PublicQueryCache(StringRedisTemplate redis, JdbcTemplate jdbc, ObjectMapper json) {
        this.redis = redis;
        this.jdbc = jdbc;
        this.json = json;
    }

    public <T> T get(String query, TypeReference<T> type, Supplier<T> loader, Object... args) {
        if (System.currentTimeMillis() < retryAfter) {
            return loader.get();
        }
        String key;
        try {
            String version = jdbc.queryForObject("""
                    SELECT CONCAT(DATABASE(), ':', config_value) FROM sys_config WHERE config_key='data.version'
                    """, String.class);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(args));
            key = "gaokao:data:v1:" + version + ":" + query + ":" + HexFormat.of().formatHex(digest);
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return json.readValue(cached, type);
            }
        } catch (Exception ex) {
            bypass(ex);
            return loader.get();
        }
        // 查询异常由原业务处理，不能因写缓存失败而重复请求数据库。
        T value = loader.get();
        try {
            redis.opsForValue().set(key, json.writeValueAsString(value), Duration.ofMinutes(5));
        } catch (Exception ex) {
            bypass(ex);
        }
        return value;
    }

    private void bypass(Exception ex) {
        retryAfter = System.currentTimeMillis() + 5_000;
        log.warn("公共数据缓存暂不可用，短暂回退至数据库 ({})", ex.getClass().getSimpleName());
    }
}
