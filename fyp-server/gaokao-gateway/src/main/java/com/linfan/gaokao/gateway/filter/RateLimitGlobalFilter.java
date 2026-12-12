package com.linfan.gaokao.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 网关轻量限流：
 * - 登录/找回密码：防止暴力尝试；
 * - 智能推荐：匿名可调用但限制计算频率；
 * - 公共数据/分享：限制批量爬取。
 *
 * 计数存放在 Redis，按“路径分组 + 客户端 IP + 分钟窗口”统计；
 * Redis 异常时放行，避免限流组件本身阻塞业务。
 */
@Component
public class RateLimitGlobalFilter implements GlobalFilter, Ordered {

    private static final int WINDOW_SECONDS = 60;

    private final ReactiveStringRedisTemplate redisTemplate;

    public RateLimitGlobalFilter(ReactiveStringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Rule rule = ruleFor(exchange.getRequest().getURI().getPath(),
                exchange.getRequest().getMethod());
        if (rule == null) {
            return chain.filter(exchange);
        }
        String ip = clientIp(exchange);
        String key = "rate:" + rule.group + ":" + ip;
        return redisTemplate.opsForValue().increment(key)
                .flatMap(count -> {
                    if (count != null && count == 1L) {
                        return redisTemplate.expire(key, Duration.ofSeconds(WINDOW_SECONDS))
                                .thenReturn(count);
                    }
                    return Mono.just(count == null ? 0L : count);
                })
                .onErrorReturn(0L) // 只对 Redis 计数失败降级，禁止重放下游请求
                .flatMap(count -> {
                    if (count > rule.limit) {
                        return tooMany(exchange, rule);
                    }
                    return chain.filter(exchange);
                });
    }

    private Rule ruleFor(String path, HttpMethod method) {
        if (HttpMethod.POST.equals(method) && "/api/user/auth/login".equals(path)) {
            return new Rule("login", 30);
        }
        if (HttpMethod.POST.equals(method)
                && ("/api/user/auth/email-code".equals(path)
                || "/api/user/auth/reset-password".equals(path))) {
            return new Rule("auth", 20);
        }
        if (HttpMethod.POST.equals(method) && ("/api/recommend/recommendation".equals(path)
                || "/api/recommend/simulation".equals(path))) {
            return new Rule("recommend", 30);
        }
        if (path.startsWith("/api/recommend/ai/")) {
            return new Rule("ai", 15);
        }
        if (HttpMethod.GET.equals(method)) {
            if (path.startsWith("/api/data/university/")
                    || path.startsWith("/api/data/major/")
                    || path.startsWith("/api/data/score/")
                    || path.startsWith("/api/data/ranking/")
                    || "/api/data/coverage".equals(path)
                    || "/api/data/notice".equals(path)) {
                return new Rule("public-data", 600);
            }
            if (path.startsWith("/api/recommend/share/")) {
                return new Rule("share", 300);
            }
        }
        return null;
    }

    private String clientIp(ServerWebExchange exchange) {
        InetSocketAddress address = exchange.getRequest().getRemoteAddress();
        return address == null || address.getAddress() == null
                ? "unknown" : address.getAddress().getHostAddress();
    }

    private Mono<Void> tooMany(ServerWebExchange exchange, Rule rule) {
        exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        exchange.getResponse().getHeaders().set("Retry-After", String.valueOf(WINDOW_SECONDS));
        String body = "{\"code\":429,\"message\":\"请求过于频繁，请稍后再试\",\"data\":null}";
        DataBuffer buffer = exchange.getResponse().bufferFactory()
                .wrap(body.getBytes(StandardCharsets.UTF_8));
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        return -90;
    }

    private record Rule(String group, int limit) {
    }
}
