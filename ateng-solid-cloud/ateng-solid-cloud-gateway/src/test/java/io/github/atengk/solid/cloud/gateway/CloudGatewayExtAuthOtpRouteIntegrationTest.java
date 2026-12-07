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
 * {@code ext-auth-otp} Cloud 网关 {@code solid-ext-auth-otp} 独立路由、
 * {@code /admin/ext/auth-otp/send} 匿名放行及非白名单路径 {@code 401} 拦截集成测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtAuthOtpRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtAuthOtpRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String AUTH_SERVICE_ID = "ateng-solid-cloud-auth";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger DOWNSTREAM_HITS = new AtomicInteger(0);
    private static HttpServer authStubServer;
    private static int authStubPort;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RouteDefinitionLocator routeDefinitionLocator;

    private final List<String> mintedLoginIds = new ArrayList<>();

    @BeforeAll
    static void startAuthStub() throws IOException {
        authStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        authStubServer.createContext("/", CloudGatewayExtAuthOtpRouteIntegrationTest::handleStubRequest);
        authStubServer.start();
        authStubPort = authStubServer.getAddress().getPort();
    }

    @AfterAll
    static void stopAuthStub() {
        if (authStubServer != null) {
            authStubServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void configureDiscoveryInstance(DynamicPropertyRegistry registry) {
        Supplier<Object> authUri = () -> "http://127.0.0.1:" + authStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + AUTH_SERVICE_ID + "[0].uri", authUri);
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
    @DisplayName("应当仅对 /admin/ext/auth-otp/send 匿名放行，非白名单路径拦截 401，且准确转发至 auth 壳")
    void shouldWhitelistOnlySendEndpointAndRouteExtAuthOtpToCloudAuth() throws IOException {
        List<RouteDefinition> routes = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routes).isNotNull();
        RouteDefinition otpRoute = routes.stream()
                .filter(r -> "solid-ext-auth-otp".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(otpRoute).isNotNull();
        assertThat(otpRoute.getOrder()).isZero();

        // 1. 匿名发码端点直接放行并转发至 ateng-solid-cloud-auth 且注入 SA-SAME-TOKEN
        EntityExchangeResult<byte[]> anonymousSendRes = webTestClient.post()
                .uri("/admin/ext/auth-otp/send")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"channel\":\"sms\",\"target\":\"13800138000\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode sendEcho = objectMapper.readTree(anonymousSendRes.getResponseBody());
        assertThat(sendEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(sendEcho.path("path").asText()).isEqualTo("/admin/ext/auth-otp/send");
        assertThat(SaSameUtil.isValid(sendEcho.path("sameToken").asText())).isTrue();

        // 2. 同前缀非 /send 路径未携带令牌必须拦截返回 401 且不穿透至认证壳
        int hitsBeforeUnauth = DOWNSTREAM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/auth-otp/status")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(DOWNSTREAM_HITS.get()).isEqualTo(hitsBeforeUnauth);

        // 3. 携带有效管理端令牌访问非白名单子路径应当正常放行并转发至认证壳
        String adminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        EntityExchangeResult<byte[]> authStatusRes = webTestClient.get()
                .uri("/admin/ext/auth-otp/status")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode statusEcho = objectMapper.readTree(authStatusRes.getResponseBody());
        assertThat(statusEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(statusEcho.path("path").asText()).isEqualTo("/admin/ext/auth-otp/status");
        assertThat(SaSameUtil.isValid(statusEcho.path("sameToken").asText())).isTrue();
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
        payload.put("service", AUTH_SERVICE_ID);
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
