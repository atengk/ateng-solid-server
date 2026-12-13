package io.github.atengk.solid.cloud.gateway;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.cloud.gateway.filter.SaTokenGatewayFilter;
import io.github.atengk.cloud.gateway.properties.AtengGatewayProperties;
import io.github.atengk.cloud.gateway.properties.AtengGatewaySecurityProperties;
import io.github.atengk.cloud.gateway.properties.AtengGatewayWebSocketProperties;
import io.github.atengk.cloud.gateway.util.GatewayQuerySanitizer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-screen} Cloud 网关三路由（{@code solid-ext-screen-ws}、{@code solid-ext-screen-public}、
 * {@code solid-ext-screen}）、{@code anonymous-only-paths} 身份头彻底清洗、{@code ticket} 审计脱敏与
 * {@code 512KB} WS 帧参数真容器集成测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtScreenRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtScreenRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String TENANT_ID_HEADER = "X-Tenant-Id";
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

    @Autowired
    private AtengGatewayProperties gatewayProperties;

    private final List<String> mintedLoginIds = new ArrayList<>();

    @BeforeAll
    static void startSystemStub() throws IOException {
        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", CloudGatewayExtScreenRouteIntegrationTest::handleStubRequest);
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
    @DisplayName("应当按三路由顺位转发至系统壳、清洗匿名路径携带的管理员/伪造头、保留 WS 512KB 基线并脱敏 ticket 日志")
    void shouldRouteCleanAnonymousHeadersAndPreserveWebSocketBaseline() throws IOException {
        AtengGatewayWebSocketProperties webSocketProperties = gatewayProperties.getWebsocket();
        assertThat(webSocketProperties).isNotNull();
        AtengGatewaySecurityProperties securityProperties = gatewayProperties.getSecurity();
        assertThat(securityProperties).isNotNull();
        assertThat(webSocketProperties.getMaxFramePayloadLength()).isEqualTo(DataSize.ofKilobytes(512));
        assertThat(webSocketProperties.isProxyPing()).isTrue();
        assertThat(securityProperties.getWsTicket().isEnabled()).isFalse();
        assertThat(securityProperties.getAnonymousOnlyPaths())
                .contains("/admin/ext/screen/ws", "/public/ext/screen/**");

        String sanitizedQuery = GatewayQuerySanitizer.sanitize("ticket=rtkt_secret_1&ws_ticket=rtkt_secret_2&mode=draft");
        assertThat(sanitizedQuery).isEqualTo("ticket=***&ws_ticket=***&mode=draft");

        List<RouteDefinition> routeDefinitions = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routeDefinitions).isNotNull();

        RouteDefinition wsRoute = routeDefinitions.stream()
                .filter(r -> "solid-ext-screen-ws".equals(r.getId()))
                .findFirst()
                .orElse(null);
        RouteDefinition publicRoute = routeDefinitions.stream()
                .filter(r -> "solid-ext-screen-public".equals(r.getId()))
                .findFirst()
                .orElse(null);
        RouteDefinition adminRoute = routeDefinitions.stream()
                .filter(r -> "solid-ext-screen".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(wsRoute).isNotNull();
        assertThat(wsRoute.getOrder()).isEqualTo(-10);
        assertThat(publicRoute).isNotNull();
        assertThat(publicRoute.getOrder()).isEqualTo(-10);
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getOrder()).isZero();

        int hitsBeforeUnauth = DOWNSTREAM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/screen/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(DOWNSTREAM_HITS.get()).isEqualTo(hitsBeforeUnauth);

        String adminToken = mintAdminToken("9910_9930", "9930", "9910", List.of("screen_tenant_admin"));

        // 1. /admin/ext/screen/ws 与 /public/ext/screen/** 顺带有效 admin token 与伪造头，经 anonymous-only-paths 必须剥离身份头
        EntityExchangeResult<byte[]> wsPassRes = webTestClient.get()
                .uri("/admin/ext/screen/ws?ticket=rtkt_smoke_123")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(USER_ID_HEADER, "999999")
                .header(TENANT_ID_HEADER, "888888")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode wsEcho = objectMapper.readTree(wsPassRes.getResponseBody());
        assertThat(wsEcho.path("path").asText()).isEqualTo("/admin/ext/screen/ws");
        assertThat(wsEcho.path("query").asText()).isEqualTo("ticket=rtkt_smoke_123");
        assertThat(wsEcho.path("userId").asText()).isEmpty();
        assertThat(wsEcho.path("tenantId").asText()).isEmpty();
        assertThat(SaSameUtil.isValid(wsEcho.path("sameToken").asText())).isTrue();

        EntityExchangeResult<byte[]> publicPassRes = webTestClient.get()
                .uri("/public/ext/screen/shares/scr_demo_123/meta")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(USER_ID_HEADER, "999999")
                .header(TENANT_ID_HEADER, "888888")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode publicEcho = objectMapper.readTree(publicPassRes.getResponseBody());
        assertThat(publicEcho.path("path").asText()).isEqualTo("/public/ext/screen/shares/scr_demo_123/meta");
        assertThat(publicEcho.path("userId").asText()).isEmpty();
        assertThat(publicEcho.path("tenantId").asText()).isEmpty();
        assertThat(SaSameUtil.isValid(publicEcho.path("sameToken").asText())).isTrue();

        // 2. /admin/ext/screen/page 携带合法 admin token 时正常抽取并透传租户与用户头
        EntityExchangeResult<byte[]> adminPassRes = webTestClient.get()
                .uri("/admin/ext/screen/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode adminEcho = objectMapper.readTree(adminPassRes.getResponseBody());
        assertThat(adminEcho.path("path").asText()).isEqualTo("/admin/ext/screen/page");
        assertThat(adminEcho.path("userId").asText()).isEqualTo("9930");
        assertThat(adminEcho.path("tenantId").asText()).isEqualTo("9910");
        assertThat(SaSameUtil.isValid(adminEcho.path("sameToken").asText())).isTrue();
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
        payload.put("query", exchange.getRequestURI().getRawQuery() == null ? "" : exchange.getRequestURI().getRawQuery());
        payload.put("sameToken", firstOrEmpty(reqHeaders, SAME_TOKEN_HEADER));
        payload.put("userId", firstOrEmpty(reqHeaders, USER_ID_HEADER));
        payload.put("tenantId", firstOrEmpty(reqHeaders, TENANT_ID_HEADER));

        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        byte[] bytes = STUB_MAPPER.writeValueAsBytes(payload);
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String firstOrEmpty(Headers headers, String name) {
        String value = headers.getFirst(name);
        return value == null ? "" : value;
    }
}
