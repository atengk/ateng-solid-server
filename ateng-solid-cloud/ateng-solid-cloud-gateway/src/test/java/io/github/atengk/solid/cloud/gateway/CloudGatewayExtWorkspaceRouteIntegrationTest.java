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
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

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
 * {@code ext-workspace} Cloud 网关路由（{@code solid-ext-workspace} 30s 超时）鉴权拦截、
 * 未登录 {@code 401} 防穿透及合法内部员工身份头与 {@code SA-SAME-TOKEN} 透传集成测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtWorkspaceRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtWorkspaceRouteIntegrationTest.class);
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
        systemStubServer.createContext("/", CloudGatewayExtWorkspaceRouteIntegrationTest::handleStubRequest);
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
    @DisplayName("/admin/ext/workspace/** 应当拦截未登录请求返回 401，并向系统壳透传合法员工身份与 SA-SAME-TOKEN")
    void shouldProtectAndRouteExtWorkspaceRequests() throws IOException {
        // 1. 校验 solid-ext-workspace 路由元数据（order=0, response-timeout=30000）
        List<RouteDefinition> routeDefinitions = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routeDefinitions).isNotNull();
        RouteDefinition workspaceRoute = routeDefinitions.stream()
                .filter(r -> "solid-ext-workspace".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(workspaceRoute).isNotNull();
        assertThat(workspaceRoute.getOrder()).isZero();
        assertThat(workspaceRoute.getUri().toString()).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(workspaceRoute.getMetadata()).containsEntry("response-timeout", 30000);

        // 2. 匿名访问同步、通讯录与全局检索三类端点均须直接返回 401 且零下游穿透
        int hitsBeforeUnauth = DOWNSTREAM_HITS.get();
        webTestClient.post()
                .uri("/admin/ext/workspace/sync/pull")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get()
                .uri("/admin/ext/workspace/directory/depts")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get()
                .uri("/admin/ext/workspace/search?keyword=test")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(DOWNSTREAM_HITS.get()).isEqualTo(hitsBeforeUnauth);

        // 3. 登录态访问三类端点应准确透传 X-User-Id、X-Tenant-Id 与有效 SA-SAME-TOKEN
        String employeeToken = mintAdminToken("1001_88", "88", "1001", List.of("employee"));

        EntityExchangeResult<byte[]> pullResult = webTestClient.post()
                .uri("/admin/ext/workspace/sync/pull")
                .contentType(MediaType.APPLICATION_JSON)
                .header(ADMIN_TOKEN_HEADER, employeeToken)
                .bodyValue("{}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        assertForwardEcho(pullResult, "/admin/ext/workspace/sync/pull", "88", "1001");

        EntityExchangeResult<byte[]> dirResult = webTestClient.get()
                .uri("/admin/ext/workspace/directory/depts")
                .header(ADMIN_TOKEN_HEADER, employeeToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        assertForwardEcho(dirResult, "/admin/ext/workspace/directory/depts", "88", "1001");

        EntityExchangeResult<byte[]> searchResult = webTestClient.get()
                .uri("/admin/ext/workspace/search?keyword=test")
                .header(ADMIN_TOKEN_HEADER, employeeToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        assertForwardEcho(searchResult, "/admin/ext/workspace/search", "88", "1001");
    }

    private void assertForwardEcho(
            EntityExchangeResult<byte[]> result,
            String expectedPath,
            String expectedUserId,
            String expectedTenantId
    ) throws IOException {
        byte[] body = result.getResponseBody();
        assertThat(body).isNotNull();
        JsonNode echo = objectMapper.readTree(body);
        assertThat(echo.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(echo.path("path").asText()).isEqualTo(expectedPath);
        assertThat(echo.path("userId").asText()).isEqualTo(expectedUserId);
        assertThat(echo.path("tenantId").asText()).isEqualTo(expectedTenantId);
        assertThat(SaSameUtil.isValid(echo.path("sameToken").asText())).isTrue();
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
}
