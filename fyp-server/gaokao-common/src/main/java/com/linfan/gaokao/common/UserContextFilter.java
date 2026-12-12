package com.linfan.gaokao.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 从网关透传的请求头中提取当前登录用户，写入 {@link UserContext}。
 *
 * 安全加固（防止绕过网关直连服务端口伪造身份）：
 *  - 网关会对所有转发请求写入内部令牌 {@link Constants#HEADER_INTERNAL_TOKEN}；
 *  - 服务端校验该令牌，缺失/错误一律 401，即使请求里带了伪造的 X-User-Id 也不会被信任；
 *  - 仅健康检查/Actuator 等少数路径允许无令牌访问，用于重启脚本与监控探活。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class UserContextFilter extends OncePerRequestFilter {

    /** 允许不携带内部令牌的探活/监控路径 */
    private static final List<String> OPEN_PATHS = List.of(
            "/api/user/ping",
            "/api/data/ping",
            "/api/analysis/ping",
            "/api/recommend/ping",
            "/error"
    );

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!isOpenPath(path) && !Constants.internalToken().equals(request.getHeader(Constants.HEADER_INTERNAL_TOKEN))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"code\":401,\"message\":\"非法访问：请求未经过网关\",\"data\":null}");
            return;
        }
        try {
            String userId = request.getHeader(Constants.HEADER_USER_ID);
            String role = request.getHeader(Constants.HEADER_ROLE);
            String jti = request.getHeader(Constants.HEADER_TOKEN_ID);
            if (userId != null && !userId.isBlank()) {
                try {
                    UserContext.set(new UserContext.LoginUser(Long.parseLong(userId), role, jti));
                } catch (NumberFormatException ignored) {
                    // 非法请求头，按未登录处理
                }
            }
            filterChain.doFilter(request, response);
        } finally {
            UserContext.clear();
        }
    }

    private boolean isOpenPath(String path) {
        if (path == null) {
            return false;
        }
        return OPEN_PATHS.contains(path) || path.startsWith("/actuator/");
    }
}
