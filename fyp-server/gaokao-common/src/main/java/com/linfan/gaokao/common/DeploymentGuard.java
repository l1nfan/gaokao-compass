package com.linfan.gaokao.common;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

/** 非本机环境禁止静默沿用开发密钥。校验实际用于验签和内部调用的值。 */
@Component
public final class DeploymentGuard {
    private static final Set<String> LOCAL = Set.of("local", "dev", "test", "default", "nacos");

    public static boolean requiresSecrets(Environment env) {
        return Arrays.stream(env.getActiveProfiles()).anyMatch(p -> !LOCAL.contains(p))
                || !Set.of("127.0.0.1", "::1", "localhost").contains(env.getProperty("server.address", "127.0.0.1"));
    }

    public DeploymentGuard(Environment env) {
        if (!requiresSecrets(env)) return;
        String token = Constants.internalToken();
        if (weak(token) || Constants.INTERNAL_TOKEN_DEFAULT.equals(token)) {
            throw new IllegalStateException("请设置独立随机的 INTERNAL_TOKEN，至少 32 字节");
        }
        String app = env.getProperty("spring.application.name");
        if ("user-service".equals(app) || "gaokao-gateway".equals(app)) {
            String jwt = System.getenv("JWT_SECRET");
            if (weak(jwt) || JwtUtil.DEFAULT_SECRET.equals(jwt) || token.equals(jwt)) {
                throw new IllegalStateException("请设置与 INTERNAL_TOKEN 不同的随机 JWT_SECRET，至少 32 字节");
            }
        }
    }

    private static boolean weak(String value) {
        return value == null || value.startsWith("replace_with_")
                || value.strip().getBytes(StandardCharsets.UTF_8).length < 32;
    }
}
