package com.linfan.gaokao.common;

/**
 * 全局常量：角色、请求头等。
 */
public final class Constants {

    private Constants() {
    }

    /** 角色：考生 */
    public static final String ROLE_STUDENT = "STUDENT";
    /** 角色：家长（邀请码绑定考生，只读） */
    public static final String ROLE_PARENT = "PARENT";
    /** 角色：管理员 */
    public static final String ROLE_ADMIN = "ADMIN";

    /** 网关透传的用户 ID 请求头 */
    public static final String HEADER_USER_ID = "X-User-Id";
    /** 网关透传的角色请求头 */
    public static final String HEADER_ROLE = "X-User-Role";
    /** 网关透传的 token 唯一标识（jti），供登出时删除 Redis 白名单 */
    public static final String HEADER_TOKEN_ID = "X-Token-Id";
    /** 网关写入的内部调用令牌请求头（防止绕过网关直连服务端口伪造身份） */
    public static final String HEADER_INTERNAL_TOKEN = "X-Internal-Token";
    /** 内部令牌环境变量名 */
    public static final String INTERNAL_TOKEN_ENV = "INTERNAL_TOKEN";
    /** 本地开发默认内部令牌；生产环境必须通过 INTERNAL_TOKEN 覆盖 */
    public static final String INTERNAL_TOKEN_DEFAULT = "gaokao-fyp-internal-dev-token-2026";

    /**
     * 当前进程使用的内部调用令牌（网关写入、各服务校验）。
     * 优先读取 JVM 系统属性（-DINTERNAL_TOKEN=...），再读环境变量；便于无 env 注入的启动脚本使用。
     */
    public static String internalToken() {
        String token = System.getProperty(INTERNAL_TOKEN_ENV);
        if (token == null || token.isBlank()) {
            token = System.getenv(INTERNAL_TOKEN_ENV);
        }
        return (token == null || token.isBlank()) ? INTERNAL_TOKEN_DEFAULT : token.trim();
    }

    /** JWT 在 Redis 中的键前缀（任务3 使用） */
    public static final String SESSION_GROUP = "gaokao:session-group:";
    public static final String REDIS_TOKEN_PREFIX = "gaokao:token:";
}
