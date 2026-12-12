package com.linfan.gaokao.common;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 工具：用户服务签发，网关校验。
 * 密钥通过环境变量 JWT_SECRET 注入，长度需不少于 32 字节（HS256 要求）。
 */
public final class JwtUtil {

    /** 默认密钥仅用于本地开发，生产环境必须通过环境变量覆盖 */
    static final String DEFAULT_SECRET = "gaokao-fyp-dev-secret-key-please-change-in-prod";

    private static final long EXPIRE_MILLIS = 24 * 60 * 60 * 1000L;

    private static final SecretKey KEY = Keys.hmacShaKeyFor(
            System.getenv().getOrDefault("JWT_SECRET", DEFAULT_SECRET).getBytes(StandardCharsets.UTF_8));

    private JwtUtil() {
    }

    /**
     * 生成 token。
     *
     * @param userId 用户 ID
     * @param role   角色
     * @param jti    token 唯一标识（用于 Redis 白名单与登出失效）
     */
    public static String createToken(Long userId, String role, String jti) {
        return createToken(userId, role, jti, false, EXPIRE_MILLIS);
    }

    public static String createToken(Long userId, String role, String jti, boolean temporary, long lifetime) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .id(jti)
                .subject(String.valueOf(userId))
                .claim(Constants.HEADER_ROLE, role)
                .claim("temporary", temporary)
                .issuedAt(new Date(now))
                .expiration(new Date(now + lifetime))
                .signWith(KEY)
                .compact();
    }

    /**
     * 解析并校验 token，失败时抛出 io.jsonwebtoken 异常。
     */
    public static Claims parse(String token) {
        return Jwts.parser().verifyWith(KEY).build().parseSignedClaims(token).getPayload();
    }

    public static long getExpireMillis() {
        return EXPIRE_MILLIS;
    }
}
