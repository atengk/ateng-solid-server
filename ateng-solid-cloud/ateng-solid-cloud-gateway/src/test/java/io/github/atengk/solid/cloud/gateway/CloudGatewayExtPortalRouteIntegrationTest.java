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
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.cloud.gateway.support.ConfigurationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
 * {@code ext-portal} Cloud 网关三路由（{@code solid-ext-portal-public-write} 高优先级紧限流、
 * {@code solid-ext-portal-public-read} 公开只读与 {@code solid-ext-portal-admin} 60s 管理通道）、
 * {@code anonymous-only-paths} 后台与移动端会话头彻底清洗、{@code ETag}/{@code 304} 协商透传、
 * 分路由 IP 限流与 {@code SA-SAME-TOKEN} 零信任透传集成测试。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "ateng.cloud.gateway.rate-limiter.enabled=true"
        }
)
@Import(CloudGatewayExtPortalRouteIntegrationTest.StubRateLimiterConfig.class)
@ActiveProfiles("test")
class CloudGatewayExtPortalRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtPortalRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String APP_LOGIN_TYPE = "app";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String APP_TOKEN_HEADER = "satoken-app";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_HEADER = "X-User-Id";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";
    private static final String BOOTSTRAP_ETAG = "\"portal-gw-etag-v1\"";

    private static final String ROUTE_PUBLIC_WRITE = "solid-ext-portal-public-write";
    private static final String ROUTE_PUBLIC_READ = "solid-ext-portal-public-read";
    private static final String ROUTE_ADMIN = "solid-ext-portal-admin";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger DOWNSTREAM_HITS = new AtomicInteger(0);
    private static final ConcurrentHashMap<String, AtomicInteger> ROUTE_RATE_LIMIT_HITS = new ConcurrentHashMap<>();
    private static HttpServer systemStubServer;
    private static int systemStubPort;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RouteDefinitionLocator routeDefinitionLocator;

    private final List<String> mintedAdminLoginIds = new ArrayList<>();
    private final List<String> mintedAppLoginIds = new ArrayList<>();

    @BeforeAll
    static void startSystemStub() throws IOException {
        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", CloudGatewayExtPortalRouteIntegrationTest::handleStubRequest);
        systemStubServer.start();
        systemStubPort = systemStubServer.getAddress().getPort();
    }

    @AfterAll
    static void stopSystemStub() {
        if (systemStubServer != null) {
            systemStubServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void configureDiscoveryInstance(DynamicPropertyRegistry registry) {
        Supplier<Object> systemUri = () -> "http://127.0.0.1:" + systemStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + SYSTEM_SERVICE_ID + "[0].uri", systemUri);
    }

    @AfterEach
    void cleanUpSessions() {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        for (String loginId : mintedAdminLoginIds) {
            try {
                adminLogic.logout(loginId);
            } catch (RuntimeException ex) {
                log.warn("测试清理网关管理端会话失败: loginId={}", loginId, ex);
            }
        }
        mintedAdminLoginIds.clear();

        StpLogic appLogic = SaTokenGatewayFilter.getOrCreateStpLogic(APP_LOGIN_TYPE);
        for (String loginId : mintedAppLoginIds) {
            try {
                appLogic.logout(loginId);
            } catch (RuntimeException ex) {
                log.warn("测试清理网关移动端会话失败: loginId={}", loginId, ex);
            }
        }
        mintedAppLoginIds.clear();
        ROUTE_RATE_LIMIT_HITS.clear();
    }

    @Test
    @DisplayName("应当验证门户三路由优先级、管理端 401/60s 超时、公开通道会话清洗、ETag/304 透传与留资紧限流")
    void shouldProtectAndRouteExtPortalRequests() throws IOException {
        // 1. 管理端路径拦截匿名请求返回 401，零下游穿透
        int hitsBeforeUnauth = DOWNSTREAM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/portal/site")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.post()
                .uri("/admin/ext/portal/downloads/upload")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .bodyValue(new byte[]{1, 2, 3})
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(DOWNSTREAM_HITS.get()).isEqualTo(hitsBeforeUnauth);

        // 2. 校验三条门户路由的顺序、下游目标服务与超时配置
        List<RouteDefinition> routeDefinitions = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routeDefinitions).isNotNull();

        RouteDefinition writeRoute = findRoute(routeDefinitions, ROUTE_PUBLIC_WRITE);
        assertThat(writeRoute).isNotNull();
        assertThat(writeRoute.getOrder()).isEqualTo(-10);
        assertThat(writeRoute.getUri().toString()).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(writeRoute.getMetadata()).containsEntry("response-timeout", 15000);

        RouteDefinition readRoute = findRoute(routeDefinitions, ROUTE_PUBLIC_READ);
        assertThat(readRoute).isNotNull();
        assertThat(readRoute.getOrder()).isZero();
        assertThat(readRoute.getUri().toString()).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(readRoute.getMetadata()).containsEntry("response-timeout", 15000);

        RouteDefinition adminRoute = findRoute(routeDefinitions, ROUTE_ADMIN);
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getOrder()).isZero();
        assertThat(adminRoute.getUri().toString()).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(adminRoute.getMetadata()).containsEntry("response-timeout", 60000);

        // 3. 签发管理端与移动端有效令牌，管理端路径正常透传合法身份头与 SA-SAME-TOKEN
        String adminToken = mintToken(ADMIN_LOGIN_TYPE, mintedAdminLoginIds, "0_1", "1", "0", List.of("super_admin"));
        String appToken = mintToken(APP_LOGIN_TYPE, mintedAppLoginIds, "2001_88", "88", "2001", List.of("member"));

        EntityExchangeResult<byte[]> adminResult = webTestClient.get()
                .uri("/admin/ext/portal/site")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode adminEcho = objectMapper.readTree(adminResult.getResponseBody());
        assertThat(adminEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(adminEcho.path("path").asText()).isEqualTo("/admin/ext/portal/site");
        assertThat(adminEcho.path("userId").asText()).isEqualTo("1");
        assertThat(adminEcho.path("tenantId").asText()).isEqualTo("0");
        assertThat(SaSameUtil.isValid(adminEcho.path("sameToken").asText())).isTrue();

        // 4. 携带有效管理端 + 移动端令牌及伪造身份头访问 /portal/bootstrap：
        //    命中 anonymous-only-paths 后必须物理清洗全部身份头、签发合法 SA-SAME-TOKEN 并完整透传 ETag
        EntityExchangeResult<byte[]> bootstrapResult = webTestClient.get()
                .uri("/portal/bootstrap")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(APP_TOKEN_HEADER, appToken)
                .header(USER_HEADER, "8888")
                .header(TENANT_HEADER, "9999")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ETAG, BOOTSTRAP_ETAG)
                .expectBody().returnResult();
        JsonNode bootstrapEcho = objectMapper.readTree(bootstrapResult.getResponseBody());
        assertThat(bootstrapEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(bootstrapEcho.path("path").asText()).isEqualTo("/portal/bootstrap");
        assertThat(SaSameUtil.isValid(bootstrapEcho.path("sameToken").asText())).isTrue();
        assertThat(bootstrapEcho.path("userId").asText()).isEmpty();
        assertThat(bootstrapEcho.path("tenantId").asText()).isEmpty();

        // 5. 携带 If-None-Match 再次访问 /portal/bootstrap 必须完整透传 HTTP 304 与 ETag（不被加解密或验签误拦截）
        webTestClient.get()
                .uri("/portal/bootstrap")
                .header(HttpHeaders.IF_NONE_MATCH, BOOTSTRAP_ETAG)
                .header(APP_TOKEN_HEADER, appToken)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.NOT_MODIFIED)
                .expectHeader().valueEquals(HttpHeaders.ETAG, BOOTSTRAP_ETAG);

        // 6. /portal/captcha 与 POST /portal/leads/** 命中高优先级紧限流路由（order=-10，本测试配额 2 次）：
        //    同时校验身份头清洗，第 3 次命中紧限流返回 429，但只读路由 /portal/home 仍可正常放行
        EntityExchangeResult<byte[]> captchaResult = webTestClient.get()
                .uri("/portal/captcha")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(APP_TOKEN_HEADER, appToken)
                .header(USER_HEADER, "7777")
                .header(TENANT_HEADER, "6666")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode captchaEcho = objectMapper.readTree(captchaResult.getResponseBody());
        assertThat(captchaEcho.path("path").asText()).isEqualTo("/portal/captcha");
        assertThat(SaSameUtil.isValid(captchaEcho.path("sameToken").asText())).isTrue();
        assertThat(captchaEcho.path("userId").asText()).isEmpty();
        assertThat(captchaEcho.path("tenantId").asText()).isEmpty();

        EntityExchangeResult<byte[]> leadResult = webTestClient.post()
                .uri("/portal/leads")
                .contentType(MediaType.APPLICATION_JSON)
                .header(APP_TOKEN_HEADER, appToken)
                .header(TENANT_HEADER, "6666")
                .bodyValue("{\"contactName\":\"测试访客\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode leadEcho = objectMapper.readTree(leadResult.getResponseBody());
        assertThat(leadEcho.path("path").asText()).isEqualTo("/portal/leads");
        assertThat(SaSameUtil.isValid(leadEcho.path("sameToken").asText())).isTrue();
        assertThat(leadEcho.path("userId").asText()).isEmpty();
        assertThat(leadEcho.path("tenantId").asText()).isEmpty();

        webTestClient.post()
                .uri("/portal/leads")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"contactName\":\"测试访客\"}")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // 只读路由独立配额仍可放行，证实高优先级写路由与只读路由严格分流
        webTestClient.get()
                .uri("/portal/home")
                .exchange()
                .expectStatus().isOk();

        assertThat(ROUTE_RATE_LIMIT_HITS.getOrDefault(ROUTE_PUBLIC_WRITE, new AtomicInteger(0)).get()).isEqualTo(3);
        assertThat(ROUTE_RATE_LIMIT_HITS.getOrDefault(ROUTE_PUBLIC_READ, new AtomicInteger(0)).get()).isEqualTo(3);
    }

    private static RouteDefinition findRoute(List<RouteDefinition> definitions, String id) {
        return definitions.stream()
                .filter(r -> id.equals(r.getId()))
                .findFirst()
                .orElse(null);
    }

    private String mintToken(
            String loginType,
            List<String> tracker,
            String loginId,
            String userId,
            String tenantId,
            List<String> roles
    ) {
        StpLogic logic = SaTokenGatewayFilter.getOrCreateStpLogic(loginType);
        String token = logic.createLoginSession(loginId);
        tracker.add(loginId);
        logic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", roles
        ));
        return token;
    }

    private static void handleStubRequest(HttpExchange exchange) throws IOException {
        DOWNSTREAM_HITS.incrementAndGet();
        Headers reqHeaders = exchange.getRequestHeaders();
        String path = exchange.getRequestURI().getPath();

        if ("/portal/bootstrap".equals(path)) {
            exchange.getResponseHeaders().set(HttpHeaders.ETAG, BOOTSTRAP_ETAG);
            exchange.getResponseHeaders().set(HttpHeaders.CACHE_CONTROL, "public, max-age=60, stale-while-revalidate=300");
            String ifNoneMatch = reqHeaders.getFirst(HttpHeaders.IF_NONE_MATCH);
            if (BOOTSTRAP_ETAG.equals(ifNoneMatch)) {
                exchange.sendResponseHeaders(HttpStatus.NOT_MODIFIED.value(), -1);
                exchange.close();
                return;
            }
        }

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("service", SYSTEM_SERVICE_ID);
        payload.put("path", path);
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

        private static final int WRITE_PERMITS_PER_KEY = 2;
        private static final int READ_PERMITS_PER_KEY = 5;

        @Bean
        @Primary
        RateLimiter<RedisRateLimiter.Config> testExtPortalPublicRateLimiter(ConfigurationService configurationService) {
            return new AbstractRateLimiter<>(
                    RedisRateLimiter.Config.class,
                    RedisRateLimiter.CONFIGURATION_PROPERTY_NAME,
                    configurationService
            ) {
                private final ConcurrentHashMap<String, AtomicInteger> counters = new ConcurrentHashMap<>();

                @Override
                public Mono<Response> isAllowed(String routeId, String id) {
                    ROUTE_RATE_LIMIT_HITS.computeIfAbsent(routeId, k -> new AtomicInteger(0)).incrementAndGet();
                    int limit = ROUTE_PUBLIC_WRITE.equals(routeId) ? WRITE_PERMITS_PER_KEY : READ_PERMITS_PER_KEY;
                    String bucketKey = routeId + ":" + id;
                    int current = counters.computeIfAbsent(bucketKey, k -> new AtomicInteger(0)).incrementAndGet();
                    boolean allowed = current <= limit;
                    int remaining = Math.max(0, limit - current);
                    return Mono.just(new Response(
                            allowed,
                            Map.of(RedisRateLimiter.REMAINING_HEADER, String.valueOf(remaining))
                    ));
                }
            };
        }
    }
}
