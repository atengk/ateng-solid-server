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
 * {@code ext-auth-social} Cloud 网关双路由优先级与分流鉴权集成测试：
 * 验证 {@code /authorize} 与 {@code /callback} 匿名放行至认证壳、
 * {@code /bindings/**} 拦截未登录 {@code 401} 且鉴权后优先走 {@code order = -10} 路由送达系统壳。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtAuthSocialRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtAuthSocialRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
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

    @Autowired
    private RouteDefinitionLocator routeDefinitionLocator;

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
    @DisplayName("应当匿名放行 /authorize 与 /callback 到认证壳，拦截未登录 /bindings 返回 401 且鉴权后优先送达系统壳")
    void shouldRouteSocialAuthToCloudAuthAndProtectBindingsToCloudSystem() throws IOException {
        List<RouteDefinition> routes = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routes).isNotNull();
        RouteDefinition bindingsRoute = routes.stream()
                .filter(r -> "solid-ext-auth-social-bindings".equals(r.getId()))
                .findFirst()
                .orElse(null);
        RouteDefinition authRoute = routes.stream()
                .filter(r -> "solid-ext-auth-social".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(bindingsRoute).isNotNull();
        assertThat(bindingsRoute.getOrder()).isEqualTo(-10);
        assertThat(authRoute).isNotNull();
        assertThat(authRoute.getOrder()).isZero();

        // 1. 匿名 /authorize 与 /callback 均直接路由至 ateng-solid-cloud-auth 且注入 SA-SAME-TOKEN
        EntityExchangeResult<byte[]> authorizeRes = webTestClient.post()
                .uri("/admin/ext/auth-social/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"providerKey\":\"github\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode authzEcho = objectMapper.readTree(authorizeRes.getResponseBody());
        assertThat(authzEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(SaSameUtil.isValid(authzEcho.path("sameToken").asText())).isTrue();

        EntityExchangeResult<byte[]> callbackRes = webTestClient.post()
                .uri("/admin/ext/auth-social/callback")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"state\":\"s1\",\"code\":\"c1\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode cbEcho = objectMapper.readTree(callbackRes.getResponseBody());
        assertThat(cbEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(SaSameUtil.isValid(cbEcho.path("sameToken").asText())).isTrue();

        // 2. 匿名访问 /bindings 与 /bindings/{key} 必须直接拦截 401，绝不穿透至系统壳
        int hitsBefore = SYSTEM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/auth-social/bindings")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.delete()
                .uri("/admin/ext/auth-social/bindings/github")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(SYSTEM_HITS.get()).isEqualTo(hitsBefore);

        // 3. 携有效管理端令牌访问 /bindings 必须精准落入优先级更高的 ateng-solid-cloud-system
        String adminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        EntityExchangeResult<byte[]> bindingsRes = webTestClient.get()
                .uri("/admin/ext/auth-social/bindings")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode bindingsEcho = objectMapper.readTree(bindingsRes.getResponseBody());
        assertThat(bindingsEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(bindingsEcho.path("path").asText()).isEqualTo("/admin/ext/auth-social/bindings");
        assertThat(SaSameUtil.isValid(bindingsEcho.path("sameToken").asText())).isTrue();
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
