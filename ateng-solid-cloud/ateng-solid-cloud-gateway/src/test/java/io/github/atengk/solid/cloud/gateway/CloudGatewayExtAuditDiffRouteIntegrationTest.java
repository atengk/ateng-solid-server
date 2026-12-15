package io.github.atengk.solid.cloud.gateway;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.cloud.gateway.constant.GatewayConstants;
import io.github.atengk.cloud.gateway.filter.GatewayTraceFilter;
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
 * {@code ext-audit-diff} Cloud 网关路由鉴权拦截及 {@code [C20]} 非法/超长 {@code X-Trace-Id}
 * 入站清洗与下游跨壳同号一致性集成测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtAuditDiffRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtAuditDiffRouteIntegrationTest.class);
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
        systemStubServer.createContext("/", CloudGatewayExtAuditDiffRouteIntegrationTest::handleStubRequest);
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
    @DisplayName("/admin/ext/audit-diff/** 应拦截未登录请求并透传合法凭证与 [C20] 清洗后的同号 X-Trace-Id")
    void shouldRejectUnauthenticatedForwardAuthorizedAndAlignC20TraceId() throws IOException {
        int hitsBefore = SYSTEM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/audit-diff/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(SYSTEM_HITS.get()).isEqualTo(hitsBefore);

        String adminToken = mintAdminToken("1001_66", "66", "1001", List.of("tenant_admin"));

        // 1. 传入合法包含冒号的 TraceId，网关原样向客户端与下游 system 服务同步传递
        String validTraceId = "gw:audit:2026.12_ok";
        EntityExchangeResult<byte[]> validRes = webTestClient.get()
                .uri("/admin/ext/audit-diff/by-trace?traceId=trace:1")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(GatewayConstants.X_TRACE_ID, validTraceId)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        String validResponseTraceId = validRes.getResponseHeaders().getFirst(GatewayConstants.X_TRACE_ID);
        JsonNode validEcho = objectMapper.readTree(validRes.getResponseBody());
        assertThat(validEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(validEcho.path("path").asText()).isEqualTo("/admin/ext/audit-diff/by-trace");
        assertThat(validEcho.path("userId").asText()).isEqualTo("66");
        assertThat(validEcho.path("tenantId").asText()).isEqualTo("1001");
        assertThat(SaSameUtil.isValid(validEcho.path("sameToken").asText())).isTrue();
        assertThat(validEcho.path("traceId").asText()).isEqualTo(validTraceId);
        assertThat(validResponseTraceId).isEqualTo(validTraceId);

        // 2. [C20] 传入超长（65位）与含非法字符 X-Trace-Id，网关丢弃并重生成合法32位ID且上下游严格同号
        String oversizedTraceId = "a".repeat(GatewayTraceFilter.MAX_TRACE_ID_LENGTH + 1);
        EntityExchangeResult<byte[]> oversizedRes = webTestClient.get()
                .uri("/admin/ext/audit-diff/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(GatewayConstants.X_TRACE_ID, oversizedTraceId)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        String sanitizedOversizedHeader = oversizedRes.getResponseHeaders().getFirst(GatewayConstants.X_TRACE_ID);
        JsonNode oversizedEcho = objectMapper.readTree(oversizedRes.getResponseBody());
        String downstreamOversizedTraceId = oversizedEcho.path("traceId").asText();
        assertThat(sanitizedOversizedHeader)
                .isNotBlank()
                .isNotEqualTo(oversizedTraceId)
                .hasSize(32)
                .satisfies(id -> assertThat(GatewayTraceFilter.isValidTraceId(id)).isTrue())
                .isEqualTo(downstreamOversizedTraceId);

        String invalidCharTraceId = "invalid$trace id";
        EntityExchangeResult<byte[]> invalidCharRes = webTestClient.get()
                .uri("/admin/ext/audit-diff/biz-types")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(GatewayConstants.X_TRACE_ID, invalidCharTraceId)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        String sanitizedInvalidHeader = invalidCharRes.getResponseHeaders().getFirst(GatewayConstants.X_TRACE_ID);
        JsonNode invalidCharEcho = objectMapper.readTree(invalidCharRes.getResponseBody());
        assertThat(sanitizedInvalidHeader)
                .isNotBlank()
                .isNotEqualTo(invalidCharTraceId)
                .hasSize(32)
                .satisfies(id -> assertThat(GatewayTraceFilter.isValidTraceId(id)).isTrue())
                .isEqualTo(invalidCharEcho.path("traceId").asText());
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
        payload.put("traceId", safeHeader(reqHeaders, GatewayConstants.X_TRACE_ID));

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
