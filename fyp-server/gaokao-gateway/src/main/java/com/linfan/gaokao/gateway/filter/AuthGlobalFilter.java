package com.linfan.gaokao.gateway.filter;

import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.gateway.config.GatewaySecurity.Identity;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Optional;

/** 只从 Spring Security 的认证结果生成内部身份头，访客不能自带身份。 */
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return exchange.<Authentication>getPrincipal()
                .map(Authentication::getPrincipal).ofType(Identity.class)
                .map(Optional::of).defaultIfEmpty(Optional.empty())
                .flatMap(identity -> chain.filter(exchange.mutate().request(r -> r.headers(headers -> {
                    headers.remove(HttpHeaders.AUTHORIZATION);
                    headers.remove(Constants.HEADER_USER_ID);
                    headers.remove(Constants.HEADER_ROLE);
                    headers.remove(Constants.HEADER_TOKEN_ID);
                    headers.set(Constants.HEADER_INTERNAL_TOKEN, Constants.internalToken());
                    identity.ifPresent(user -> {
                        headers.set(Constants.HEADER_USER_ID, user.id());
                        headers.set(Constants.HEADER_ROLE, user.role());
                        headers.set(Constants.HEADER_TOKEN_ID, user.jti());
                    });
                })).build()));
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
