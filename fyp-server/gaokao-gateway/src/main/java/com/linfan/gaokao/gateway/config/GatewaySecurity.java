package com.linfan.gaokao.gateway.config;

import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.common.JwtUtil;
import io.jsonwebtoken.Claims;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.*;
import org.springframework.security.authentication.*;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.AuthenticationWebFilter;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/** 无状态 Bearer 认证。业务服务继续校验对象归属和家长绑定。 */
@Configuration
public class GatewaySecurity {
    public record Identity(String id, String role, String jti) {}
    private static final String[] GUEST_POST = {
            "/api/recommend/recommendation", "/api/recommend/simulation",
            "/api/recommend/ai/intent", "/api/recommend/ai/explain"
    };
    private static final ServerWebExchangeMatcher PUBLIC = ServerWebExchangeMatchers.matchers(
            ServerWebExchangeMatchers.pathMatchers(HttpMethod.OPTIONS, "/**"),
            ServerWebExchangeMatchers.pathMatchers(HttpMethod.POST, "/api/user/auth/login",
                    "/api/user/auth/register", "/api/user/auth/email-code", "/api/user/auth/reset-password"),
            ServerWebExchangeMatchers.pathMatchers(HttpMethod.GET, "/api/user/ping", "/actuator/health",
                    "/api/data/university/**", "/api/data/major/**", "/api/data/score/**",
                    "/api/data/ranking/**", "/api/data/notice", "/api/data/coverage",
                    "/api/recommend/share/**", "/api/recommend/ai/status"));

    @Bean
    ReactiveAuthenticationManager bearerManager(ReactiveStringRedisTemplate redis) {
        return auth -> Mono.defer(() -> {
            Claims claims;
            try {
                claims = JwtUtil.parse((String) auth.getCredentials());
            } catch (RuntimeException e) {
                return Mono.error(new BadCredentialsException("登录凭证无效或已过期"));
            }
            Identity identity = new Identity(claims.getSubject(), claims.get(Constants.HEADER_ROLE, String.class),
                    claims.getId());
            var values = redis.opsForValue();
            return Mono.zip(values.get(Constants.REDIS_TOKEN_PREFIX + identity.jti()),
                            values.get(Constants.SESSION_GROUP + identity.id()))
                    .onErrorMap(e -> new AuthenticationServiceException("登录服务暂不可用", e))
                    .filter(keys -> keys.getT1().equals(identity.id() + ":" + keys.getT2()))
                    .switchIfEmpty(Mono.error(new BadCredentialsException("登录已失效，请重新登录")))
                    .map(keys -> UsernamePasswordAuthenticationToken.authenticated(identity, null,
                            AuthorityUtils.createAuthorityList(Boolean.TRUE.equals(claims.get("temporary"))
                                    ? "CHANGE_PASSWORD" : "ROLE_" + identity.role())));
        });
    }

    @Bean
    SecurityWebFilterChain apiSecurity(ServerHttpSecurity http, ReactiveAuthenticationManager bearerManager) {
        var tokenFilter = new AuthenticationWebFilter(bearerManager);
        tokenFilter.setServerAuthenticationConverter(exchange -> PUBLIC.matches(exchange).flatMap(match -> {
            String value = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            if (match.isMatch() || value == null) return Mono.empty();
            if (!value.startsWith("Bearer ")) return Mono.error(new BadCredentialsException("登录凭证格式错误"));
            return Mono.just(UsernamePasswordAuthenticationToken.unauthenticated("bearer", value.substring(7).trim()));
        }));
        tokenFilter.setAuthenticationFailureHandler((web, error) -> reject(web.getExchange(),
                error instanceof AuthenticationServiceException ? 503 : 401, error.getMessage()));

        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .requestCache(ServerHttpSecurity.RequestCacheSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .addFilterAt(tokenFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .exceptionHandling(spec -> spec
                        .authenticationEntryPoint((ex, e) -> reject(ex, 401, "未登录或登录已过期"))
                        .accessDeniedHandler((ex, e) -> reject(ex, 403, "当前账号无权访问，请确认角色及密码状态")))
                .authorizeExchange(auth -> auth
                        .matchers(PUBLIC).permitAll()
                        .pathMatchers("/api/user/auth/me", "/api/user/auth/logout",
                                "/api/user/auth/change-password").authenticated()
                        .pathMatchers(HttpMethod.POST, GUEST_POST).access((principal, context) -> principal
                                .map(p -> p.getAuthorities().stream()
                                        .noneMatch(a -> "CHANGE_PASSWORD".equals(a.getAuthority())))
                                .defaultIfEmpty(true)
                                .map(org.springframework.security.authorization.AuthorizationDecision::new))
                        .pathMatchers("/api/user/admin/**", "/api/data/admin/**",
                                "/api/recommend/evaluate/backtest").hasRole(Constants.ROLE_ADMIN)
                        .pathMatchers("/api/user/profile", "/api/user/parent/invite-code/**",
                                "/api/user/parent/parents/**", "/api/recommend/plan/*/submit")
                                .hasRole(Constants.ROLE_STUDENT)
                        .pathMatchers("/api/user/parent/**", "/api/recommend/plan/children",
                                "/api/recommend/plan/student/**").hasRole(Constants.ROLE_PARENT)
                        .anyExchange().hasAnyRole(Constants.ROLE_STUDENT, Constants.ROLE_PARENT, Constants.ROLE_ADMIN))
                .build();
    }

    private static Mono<Void> reject(ServerWebExchange ex, int code, String message) {
        var response = ex.getResponse();
        response.setStatusCode(HttpStatus.valueOf(code));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String json = "{\"code\":" + code + ",\"message\":\"" + message + "\",\"data\":null}";
        return response.writeWith(Mono.just(response.bufferFactory().wrap(json.getBytes(StandardCharsets.UTF_8))));
    }
}
