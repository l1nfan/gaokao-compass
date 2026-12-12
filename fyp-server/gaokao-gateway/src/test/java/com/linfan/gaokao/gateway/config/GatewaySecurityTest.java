package com.linfan.gaokao.gateway.config;

import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.common.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.Mockito.*;

/** 运行实际的 Spring Security 过滤链，仅将 Redis 与下游 HTTP 服务替换为内存桩。 */
class GatewaySecurityTest {
    private final Map<String, String> sessions = new HashMap<>();
    private ReactiveValueOperations<String, String> values;
    private WebTestClient client;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var redis = mock(ReactiveStringRedisTemplate.class);
        values = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> Mono.justOrEmpty(sessions.get(call.getArgument(0, String.class))));
        var config = new GatewaySecurity();
        var security = config.apiSecurity(ServerHttpSecurity.http(), config.bearerManager(redis));
        client = WebTestClient.bindToWebHandler(exchange -> exchange.<Authentication>getPrincipal()
                        .map(auth -> auth.getPrincipal() instanceof GatewaySecurity.Identity user
                                ? user.id() + "/" + user.role() : "guest")
                        .defaultIfEmpty("guest")
                        .flatMap(text -> {
                            var response = exchange.getResponse();
                            response.getHeaders().setContentType(MediaType.TEXT_PLAIN);
                            return response.writeWith(Mono.just(response.bufferFactory()
                                    .wrap(text.getBytes(StandardCharsets.UTF_8))));
                        }))
                .webFilter(new WebFilterChainProxy(security))
                .build();
    }

    private String login(long id, String role, boolean temporary) {
        String tokenId = "test-session-" + id;
        sessions.put(Constants.REDIS_TOKEN_PREFIX + tokenId, id + ":group-a");
        sessions.put(Constants.SESSION_GROUP + id, "group-a");
        return "Bearer " + JwtUtil.createToken(id, role, tokenId, temporary, 60_000);
    }

    private WebTestClient.ResponseSpec get(String path, String header) {
        return client.get().uri(path).header(HttpHeaders.AUTHORIZATION, header).exchange();
    }

    @Test
    void publicQueriesAndGuestRecommendationAreAnonymousButPrivateRoutesAreProtected() {
        client.get().uri("/api/data/coverage?examYear=2025").exchange()
                .expectStatus().isOk().expectBody(String.class).isEqualTo("guest");
        get("/api/data/major/page", "Bearer stale")
                .expectStatus().isOk().expectBody(String.class).isEqualTo("guest");
        client.post().uri("/api/recommend/recommendation").exchange()
                .expectStatus().isOk().expectBody(String.class).isEqualTo("guest");
        client.post().uri("/api/recommend/simulation").exchange()
                .expectStatus().isOk().expectBody(String.class).isEqualTo("guest");
        client.get().uri("/api/recommend/simulation").exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/data/major/page").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/recommend/plan").exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo(401);
        verifyNoInteractions(values);
    }

    @Test
    void signedJwtNeedsBothTheMatchingTokenEntryAndCurrentAccountGroup() {
        String header = login(17, Constants.ROLE_STUDENT, false);
        String path = "/api/user/auth/me";
        get(path, header).expectStatus().isOk().expectBody(String.class).isEqualTo("17/STUDENT");
        sessions.put(Constants.SESSION_GROUP + 17, "group-b");
        get(path, header).expectStatus().isUnauthorized();
        sessions.remove(Constants.SESSION_GROUP + 17);
        get(path, header).expectStatus().isUnauthorized();
        sessions.put(Constants.SESSION_GROUP + 17, "group-a");
        sessions.put(Constants.REDIS_TOKEN_PREFIX + "test-session-17", "18:group-a");
        get(path, header).expectStatus().isUnauthorized();
        sessions.remove(Constants.REDIS_TOKEN_PREFIX + "test-session-17");
        get(path, header).expectStatus().isUnauthorized();
    }

    @Test
    void malformedOrExpiredTokenNeverAuthenticates() {
        String path = "/api/user/auth/me";
        get(path, "Bearer invalid").expectStatus().isUnauthorized();
        get(path, "Bearer " + JwtUtil.createToken(1L, Constants.ROLE_STUDENT, "expired", false, -60_000))
                .expectStatus().isUnauthorized();
        verifyNoInteractions(values);
    }

    @Test
    void redisErrorOnProtectedRouteReturnsServiceUnavailable() {
        String header = login(1, Constants.ROLE_STUDENT, false);
        doReturn(Mono.error(new IllegalStateException("offline"))).when(values).get(Constants.SESSION_GROUP + 1);
        get("/api/user/auth/me", header).expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo(503);
    }

    @Test
    void roleSpecificRoutesRequireTheCorrectRole() {
        String student = login(1, Constants.ROLE_STUDENT, false);
        String parent = login(2, Constants.ROLE_PARENT, false);
        String admin = login(3, Constants.ROLE_ADMIN, false);
        get("/api/data/admin/stats", admin).expectStatus().isOk();
        get("/api/data/admin/stats", student).expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo(403);
        get("/api/recommend/evaluate/backtest", parent).expectStatus().isForbidden();
        get("/api/recommend/plan/children", parent).expectStatus().isOk();
        get("/api/recommend/plan/children", student).expectStatus().isForbidden();
        client.post().uri("/api/recommend/plan/10/submit").header(HttpHeaders.AUTHORIZATION, student)
                .exchange().expectStatus().isOk();
        client.post().uri("/api/recommend/plan/10/submit").header(HttpHeaders.AUTHORIZATION, parent)
                .exchange().expectStatus().isForbidden();
    }

    @Test
    void temporaryPasswordOnlyAllowsAccountRecoveryAndPublicData() {
        String temporary = login(1, Constants.ROLE_ADMIN, true);
        get("/api/user/auth/me", temporary).expectStatus().isOk();
        client.post().uri("/api/user/auth/change-password").header(HttpHeaders.AUTHORIZATION, temporary)
                .exchange().expectStatus().isOk();
        client.post().uri("/api/user/auth/logout").header(HttpHeaders.AUTHORIZATION, temporary)
                .exchange().expectStatus().isOk();
        get("/api/data/admin/stats", temporary).expectStatus().isForbidden();
        get("/api/recommend/plan", temporary).expectStatus().isForbidden();
        client.post().uri("/api/recommend/recommendation").header(HttpHeaders.AUTHORIZATION, temporary)
                .exchange().expectStatus().isForbidden();
        get("/api/data/score/filters", temporary).expectStatus().isOk();
    }
}
