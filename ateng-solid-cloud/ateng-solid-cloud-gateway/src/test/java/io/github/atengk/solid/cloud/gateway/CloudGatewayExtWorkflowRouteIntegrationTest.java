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
import org.springframework.http.HttpStatus;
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
 * {@code ext-workflow} Cloud 网关拦截未登录请求 401 及合法管理端会话携带 {@code SA-SAME-TOKEN}
 * 转发至 {@code ateng-solid-cloud-system} 集成测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtWorkflowRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtWorkflowRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_HEADER = "X-User-Id";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger SYSTEM_HITS = new AtomicInteger(0);
    private static HttpServer systemStubServer;
    private static int systemStubPort;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<String> mintedLoginIds = new ArrayList<>();

    @BeforeAll
    static void startDownstreamStub() throws IOException {
        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", CloudGatewayExtWorkflowRouteIntegrationTest::handleStubRequest);
        systemStubServer.start();
        systemStubPort = systemStubServer.getAddress().getPort();
    }

    @AfterAll
    static void stopDownstreamStub() {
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
    @DisplayName("/admin/ext/workflow/** 应强拦截未登录 401 且仅向持合法凭证请求转发至 system 服务")
    void shouldRejectUnauthenticatedRequestsAndForwardAuthorizedWorkflowTraffic() throws IOException {
        int hitsBefore = SYSTEM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/workflow/tasks/todo/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(SYSTEM_HITS.get()).isEqualTo(hitsBefore);

        String adminToken = mintAdminToken("1001_66", "66", "1001", List.of("tenant_user"));
        EntityExchangeResult<byte[]> todoRes = webTestClient.get()
                .uri("/admin/ext/workflow/tasks/todo/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode todoEcho = objectMapper.readTree(todoRes.getResponseBody());
        assertThat(todoEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(todoEcho.path("path").asText()).isEqualTo("/admin/ext/workflow/tasks/todo/page");
        assertThat(todoEcho.path("userId").asText()).isEqualTo("66");
        assertThat(todoEcho.path("tenantId").asText()).isEqualTo("1001");
        assertThat(SaSameUtil.isValid(todoEcho.path("sameToken").asText())).isTrue();

        EntityExchangeResult<byte[]> manageRes = webTestClient.get()
                .uri("/admin/ext/workflow/manage/instances/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode manageEcho = objectMapper.readTree(manageRes.getResponseBody());
        assertThat(manageEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(manageEcho.path("path").asText()).isEqualTo("/admin/ext/workflow/manage/instances/page");
        assertThat(SaSameUtil.isValid(manageEcho.path("sameToken").asText())).isTrue();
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
        SYSTEM_HITS.incrementAndGet();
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
