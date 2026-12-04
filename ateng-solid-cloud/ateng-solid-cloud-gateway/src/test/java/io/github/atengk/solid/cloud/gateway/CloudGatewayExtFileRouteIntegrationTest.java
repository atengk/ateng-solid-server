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
 * {@code ext-file} Cloud 网关 {@code solid-ext-file} 路由（60s 独立超时）、未登录 {@code 401} 拦截与 {@code SA-SAME-TOKEN} 透传集成测试（随扩展裁剪同步剥离）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtFileRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtFileRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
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
        systemStubServer.createContext("/", CloudGatewayExtFileRouteIntegrationTest::handleStubRequest);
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
    @DisplayName("应当拦截未登录 /admin/ext/file/** 返回 401，并按 solid-ext-file 60s 路由转发且注入 SA-SAME-TOKEN")
    void shouldProtectAndRouteExtFileRequestsWithDedicatedTimeout() throws IOException {
        int hitsBeforeUnauth = DOWNSTREAM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/file/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(DOWNSTREAM_HITS.get()).isEqualTo(hitsBeforeUnauth);

        List<RouteDefinition> routeDefinitions = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routeDefinitions).isNotNull();
        RouteDefinition extFileRoute = routeDefinitions.stream()
                .filter(r -> "solid-ext-file".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(extFileRoute).isNotNull();
        assertThat(extFileRoute.getUri().toString()).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(extFileRoute.getMetadata()).containsEntry("response-timeout", 60000);

        String adminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        EntityExchangeResult<byte[]> result = webTestClient.get()
                .uri("/admin/ext/file/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        byte[] body = result.getResponseBody();
        assertThat(body).isNotNull();
        JsonNode extFileEcho = objectMapper.readTree(body);
        assertThat(extFileEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(extFileEcho.path("path").asText()).isEqualTo("/admin/ext/file/page");
        assertThat(SaSameUtil.isValid(extFileEcho.path("sameToken").asText())).isTrue();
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
        String sameToken = reqHeaders.getFirst(SAME_TOKEN_HEADER);
        payload.put("sameToken", sameToken == null ? "" : sameToken);

        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        byte[] bytes = STUB_MAPPER.writeValueAsBytes(payload);
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
