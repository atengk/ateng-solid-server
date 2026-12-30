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
 * {@code ext-desktop} Cloud 网关双路由（{@code solid-ext-desktop-public} 公开匿名防刷通道与
 * {@code solid-ext-desktop} 30s 管理/心跳通道）、未登录 {@code 401} 拦截、{@code anonymous-only-paths}
 * 身份头彻底清洗、{@code ipKeyResolver} IP 限流与 {@code SA-SAME-TOKEN} 透传集成测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "ateng.cloud.gateway.rate-limiter.enabled=true"
        }
)
@Import(CloudGatewayExtDesktopRouteIntegrationTest.StubRateLimiterConfig.class)
@ActiveProfiles("test")
class CloudGatewayExtDesktopRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtDesktopRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_HEADER = "X-User-Id";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger DOWNSTREAM_HITS = new AtomicInteger(0);
    private static HttpServer systemStubServer;
    private static int systemStubPort;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RouteDefinitionLocator routeDefinitionLocator;

    private final List<String> mintedLoginIds = new ArrayList<>();

    @BeforeAll
    static void startSystemStub() throws IOException {
        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", CloudGatewayExtDesktopRouteIntegrationTest::handleStubRequest);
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
    @DisplayName("应当拦截未登录 /admin/ext/desktop/** 返回 401，验证双路由参数、匿名更新与擦除通道清洗身份头并按 IP 限流")
    void shouldProtectAndRouteExtDesktopRequests() throws IOException {
        // 1. 管理与心跳路径拦截匿名请求返回 401，不得穿透下游系统壳
        int hitsBeforeUnauth = DOWNSTREAM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/desktop/releases/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get()
                .uri("/admin/ext/desktop/devices/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(DOWNSTREAM_HITS.get()).isEqualTo(hitsBeforeUnauth);

        // 2. 校验 solid-ext-desktop-public（order=-10, 15s）与 solid-ext-desktop（order=0, 30s）双路由定义
        List<RouteDefinition> routeDefinitions = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routeDefinitions).isNotNull();

        RouteDefinition publicRoute = routeDefinitions.stream()
                .filter(r -> "solid-ext-desktop-public".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(publicRoute).isNotNull();
        assertThat(publicRoute.getOrder()).isEqualTo(-10);
        assertThat(publicRoute.getUri().toString()).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(publicRoute.getMetadata()).containsEntry("response-timeout", 15000);

        RouteDefinition adminRoute = routeDefinitions.stream()
                .filter(r -> "solid-ext-desktop".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getOrder()).isZero();
        assertThat(adminRoute.getUri().toString()).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(adminRoute.getMetadata()).containsEntry("response-timeout", 30000);

        // 3. 登录态访问管理端路由应透传合法用户、租户与有效 SA-SAME-TOKEN
        String adminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        EntityExchangeResult<byte[]> adminResult = webTestClient.get()
                .uri("/admin/ext/desktop/releases/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        byte[] adminBody = adminResult.getResponseBody();
        assertThat(adminBody).isNotNull();
        JsonNode adminEcho = objectMapper.readTree(adminBody);
        assertThat(adminEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(adminEcho.path("path").asText()).isEqualTo("/admin/ext/desktop/releases/page");
        assertThat(adminEcho.path("userId").asText()).isEqualTo("1");
        assertThat(adminEcho.path("tenantId").asText()).isEqualTo("0");
        assertThat(SaSameUtil.isValid(adminEcho.path("sameToken").asText())).isTrue();

        // 4. 公开更新清单端点命中 anonymous-only-paths：即使携带有效管理端令牌与伪造身份头，也必须彻底剥离身份头并保留 SA-SAME-TOKEN
        EntityExchangeResult<byte[]> updateResult = webTestClient.get()
                .uri("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(USER_HEADER, "8888")
                .header(TENANT_HEADER, "9999")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        byte[] updateBody = updateResult.getResponseBody();
        assertThat(updateBody).isNotNull();
        JsonNode updateEcho = objectMapper.readTree(updateBody);
        assertThat(updateEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(updateEcho.path("path").asText()).isEqualTo("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0");
        assertThat(SaSameUtil.isValid(updateEcho.path("sameToken").asText())).isTrue();
        assertThat(updateEcho.path("userId").asText()).isEmpty();
        assertThat(updateEcho.path("tenantId").asText()).isEmpty();

        // 5. 公开防伪远程擦除核验端点同样剥离身份头并透传 SA-SAME-TOKEN（同 IP 第 2 次命中）
        EntityExchangeResult<byte[]> wipeCheckResult = webTestClient.post()
                .uri("/public/ext/desktop/devices/wipe-check")
                .contentType(MediaType.APPLICATION_JSON)
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(USER_HEADER, "8888")
                .header(TENANT_HEADER, "9999")
                .bodyValue("{}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        byte[] wipeCheckBody = wipeCheckResult.getResponseBody();
        assertThat(wipeCheckBody).isNotNull();
        JsonNode wipeCheckEcho = objectMapper.readTree(wipeCheckBody);
        assertThat(wipeCheckEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(wipeCheckEcho.path("path").asText()).isEqualTo("/public/ext/desktop/devices/wipe-check");
        assertThat(SaSameUtil.isValid(wipeCheckEcho.path("sameToken").asText())).isTrue();
        assertThat(wipeCheckEcho.path("userId").asText()).isEmpty();
        assertThat(wipeCheckEcho.path("tenantId").asText()).isEmpty();

        // 6. 同一客户端 IP 第 3 次放行，第 4 次触发 RequestRateLimiter + ipKeyResolver 限流拦截 429
        webTestClient.get()
                .uri("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0/policy")
                .exchange()
                .expectStatus().isOk();
        webTestClient.get()
                .uri("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0/policy")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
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

    private static void handleStubRequest(HttpExchange exchange) throws IOException {
        DOWNSTREAM_HITS.incrementAndGet();
        Headers reqHeaders = exchange.getRequestHeaders();
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("service", SYSTEM_SERVICE_ID);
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
        RateLimiter<RedisRateLimiter.Config> testExtDesktopPublicRateLimiter(ConfigurationService configurationService) {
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
