package io.github.atengk.solid.cloud.gateway;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.cloud.gateway.filter.SaTokenGatewayFilter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cloud.gateway.filter.ratelimit.AbstractRateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.support.ConfigurationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-open-platform} Cloud 网关双路由、{@code C14 anonymous-only-paths} 会话剥离清洗与
 * {@code C15 HeaderKeyResolver} 按 {@code X-App-Key} 限流集成测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "ateng.cloud.gateway.rate-limiter.enabled=true",
                "ateng.cloud.gateway.rate-limiter.header-name=X-App-Key",
                "ateng.cloud.gateway.rate-limiter.header-fallback-to-ip=true"
        }
)
@Import(CloudGatewayExtOpenPlatformRouteIntegrationTest.StubRateLimiterConfig.class)
@ActiveProfiles("test")
class CloudGatewayExtOpenPlatformRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtOpenPlatformRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_HEADER = "X-User-Id";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String AUTH_SERVICE_ID = "ateng-solid-cloud-auth";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger SYSTEM_HITS = new AtomicInteger(0);
    private static HttpServer authStubServer;
    private static HttpServer systemStubServer;
    private static int authStubPort;
    private static int systemStubPort;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<String> mintedLoginIds = new ArrayList<>();

    @BeforeAll
    static void startDownstreamStubs() throws IOException {
        authStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        authStubServer.createContext("/", ex -> handleStubRequest(ex, AUTH_SERVICE_ID, false));
        authStubServer.start();
        authStubPort = authStubServer.getAddress().getPort();

        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", ex -> handleStubRequest(ex, SYSTEM_SERVICE_ID, true));
        systemStubServer.start();
        systemStubPort = systemStubServer.getAddress().getPort();
    }

    @AfterAll
    static void stopDownstreamStubs() {
        if (authStubServer != null) {
            authStubServer.stop(0);
        }
        if (systemStubServer != null) {
            systemStubServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void configureDiscoveryInstances(DynamicPropertyRegistry registry) {
        Supplier<Object> authUri = () -> "http://127.0.0.1:" + authStubPort;
        Supplier<Object> systemUri = () -> "http://127.0.0.1:" + systemStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + AUTH_SERVICE_ID + "[0].uri", authUri);
        registry.add("spring.cloud.discovery.client.simple.instances." + SYSTEM_SERVICE_ID + "[0].uri", systemUri);
    }

    @AfterEach
    void cleanUpSessions() {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        for (String loginId : mintedLoginIds) {
            try {
                adminLogic.logout(loginId);
            } catch (RuntimeException ex) {
                log.warn("测试清理网关登录会话失败: loginId={}", loginId, ex);
            }
        }
        mintedLoginIds.clear();
    }

    @Test
    @DisplayName("/admin/ext/open-platform/** 应拦截未登录 401；/open/** 应彻底剥离管理端身份与伪造租户并按 X-App-Key 限流")
    void shouldRouteOpenPlatformCleanseAnonymousChannelAndRateLimitByAppKey() throws IOException {
        // 1. 管理端路由拦截匿名请求返回 401，登录后带 SA-SAME-TOKEN 送达系统壳
        int hitsBefore = SYSTEM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/open-platform/apps/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(SYSTEM_HITS.get()).isEqualTo(hitsBefore);

        String adminToken = mintAdminToken("2002_11", "11", "2002", List.of("tenant_admin"));
        EntityExchangeResult<byte[]> adminRes = webTestClient.get()
                .uri("/admin/ext/open-platform/scopes")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode adminEcho = objectMapper.readTree(adminRes.getResponseBody());
        assertThat(adminEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(adminEcho.path("userId").asText()).isEqualTo("11");
        assertThat(adminEcho.path("tenantId").asText()).isEqualTo("2002");
        assertThat(SaSameUtil.isValid(adminEcho.path("sameToken").asText())).isTrue();

        // 2. 携带有效管理端 satoken-admin 与伪造 X-Tenant-Id 访问 /open/v1/ping：
        //    命中 anonymous-only-paths 后必须清空 X-User-Id / X-Tenant-Id，仅保留合法 SA-SAME-TOKEN
        EntityExchangeResult<byte[]> openRes = webTestClient.get()
                .uri("/open/v1/ping")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(TENANT_HEADER, "9999")
                .header(USER_HEADER, "8888")
                .header("X-App-Key", "ak_gw_alpha")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode openEcho = objectMapper.readTree(openRes.getResponseBody());
        assertThat(openEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(openEcho.path("path").asText()).isEqualTo("/open/v1/ping");
        assertThat(SaSameUtil.isValid(openEcho.path("sameToken").asText())).isTrue();
        assertThat(openEcho.path("userId").asText()).isEmpty();
        assertThat(openEcho.path("tenantId").asText()).isEmpty();

        // 3. 同一 X-App-Key 第 2/3 次放行，第 4 次被 RequestRateLimiter + HeaderKeyResolver 限流拦截 429；
        //    另一 X-App-Key 拥有独立桶仍可正常放行
        webTestClient.get()
                .uri("/open/v1/ping")
                .header("X-App-Key", "ak_gw_alpha")
                .exchange()
                .expectStatus().isOk();
        webTestClient.get()
                .uri("/open/v1/ping")
                .header("X-App-Key", "ak_gw_alpha")
                .exchange()
                .expectStatus().isOk();
        webTestClient.get()
                .uri("/open/v1/ping")
                .header("X-App-Key", "ak_gw_alpha")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        webTestClient.get()
                .uri("/open/v1/ping")
                .header("X-App-Key", "ak_gw_beta")
                .exchange()
                .expectStatus().isOk();
    }

    private String mintAdminToken(String loginId, String userId, String tenantId, List<String> roles) {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        String token = adminLogic.createLoginSession(loginId);
        mintedLoginIds.add(loginId);
        adminLogic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", roles
        ));
        return token;
    }

    private static void handleStubRequest(
            HttpExchange exchange,
            String serviceId,
            boolean trackSystemHits
    ) throws IOException {
        if (trackSystemHits) {
            SYSTEM_HITS.incrementAndGet();
        }
        Headers reqHeaders = exchange.getRequestHeaders();
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("service", serviceId);
        payload.put("path", exchange.getRequestURI().getPath());
        payload.put("sameToken", safeHeader(reqHeaders, SAME_TOKEN_HEADER));
        payload.put("userId", safeHeader(reqHeaders, USER_HEADER));
        payload.put("tenantId", safeHeader(reqHeaders, TENANT_HEADER));

        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        byte[] bytes = STUB_MAPPER.writeValueAsBytes(payload);
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String safeHeader(Headers headers, String name) {
        String value = headers.getFirst(name);
        return value == null ? "" : value;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubRateLimiterConfig {

        private static final int PERMITS_PER_KEY = 3;

        @Bean
        @Primary
        RateLimiter<RedisRateLimiter.Config> testGatewayRateLimiter(ConfigurationService configurationService) {
            return new AbstractRateLimiter<>(
                    RedisRateLimiter.Config.class,
                    RedisRateLimiter.CONFIGURATION_PROPERTY_NAME,
                    configurationService
            ) {
                private final ConcurrentHashMap<String, AtomicInteger> counters = new ConcurrentHashMap<>();

                @Override
                public Mono<Response> isAllowed(String routeId, String id) {
                    int current = counters.computeIfAbsent(id, k -> new AtomicInteger(0)).incrementAndGet();
                    boolean allowed = current <= PERMITS_PER_KEY;
                    int remaining = Math.max(0, PERMITS_PER_KEY - current);
                    return Mono.just(new Response(
                            allowed,
                            Map.of(RedisRateLimiter.REMAINING_HEADER, String.valueOf(remaining))
                    ));
                }
            };
        }
    }
}
