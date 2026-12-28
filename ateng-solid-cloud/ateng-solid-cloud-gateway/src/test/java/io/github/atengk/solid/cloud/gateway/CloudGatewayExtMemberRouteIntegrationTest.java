package io.github.atengk.solid.cloud.gateway;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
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
 * {@code ext-member} Cloud 网关三路由分流、{@code C26} 路径级匿名租户头与非法格式拦截、
 * {@code admin}/{@code app} 双登录体系隔离防伪造以及网关侧 {@code dynamic-active-timeout} 一致性集成测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtMemberRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtMemberRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String APP_LOGIN_TYPE = "app";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String APP_TOKEN_HEADER = "satoken-app";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String USER_HEADER = "X-User-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String AUTH_SERVICE_ID = "ateng-solid-cloud-auth";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger AUTH_HITS = new AtomicInteger(0);
    private static final AtomicInteger SYSTEM_HITS = new AtomicInteger(0);

    private static HttpServer authStubServer;
    private static HttpServer systemStubServer;
    private static int authStubPort;
    private static int systemStubPort;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<String> mintedAdminLoginIds = new ArrayList<>();
    private final List<String> mintedAppLoginIds = new ArrayList<>();

    @BeforeAll
    static void startDownstreamStubs() throws IOException {
        authStubServer = startStubServer(AUTH_SERVICE_ID, AUTH_HITS);
        systemStubServer = startStubServer(SYSTEM_SERVICE_ID, SYSTEM_HITS);
        authStubPort = authStubServer.getAddress().getPort();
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
    static void configureDiscovery(DynamicPropertyRegistry registry) {
        Supplier<Object> authUri = () -> "http://127.0.0.1:" + authStubPort;
        Supplier<Object> systemUri = () -> "http://127.0.0.1:" + systemStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + AUTH_SERVICE_ID + "[0].uri", authUri);
        registry.add("spring.cloud.discovery.client.simple.instances." + SYSTEM_SERVICE_ID + "[0].uri", systemUri);
    }

    @AfterEach
    void cleanUpSessions() {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        for (String id : mintedAdminLoginIds) {
            try {
                adminLogic.logout(id);
            } catch (RuntimeException ex) {
                log.warn("清理管理端测试会话失败: loginId={}", id, ex);
            }
        }
        mintedAdminLoginIds.clear();

        StpLogic appLogic = SaTokenGatewayFilter.getOrCreateStpLogic(APP_LOGIN_TYPE);
        for (String id : mintedAppLoginIds) {
            try {
                appLogic.logout(id);
            } catch (RuntimeException ex) {
                log.warn("清理 C 端测试会话失败: loginId={}", id, ex);
            }
        }
        mintedAppLoginIds.clear();
    }

    @Test
    @DisplayName("C26 路径级匿名租户头：/app/auth/boot-config 合法透传、非法 400、/admin/** 匿名仍剥离")
    void shouldEnforceC26AllowHeaderPathsOnAnonymousRequests() throws IOException {
        // 1. 合法 X-Tenant-Id 匿名访问 /app/auth/boot-config -> 放行至 cloud-auth 并透传 X-Tenant-Id + SA-SAME-TOKEN
        EntityExchangeResult<byte[]> okRes = webTestClient.get()
                .uri("/app/auth/boot-config")
                .header(TENANT_HEADER, "2001")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode okEcho = objectMapper.readTree(okRes.getResponseBody());
        assertThat(okEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(okEcho.path("tenantId").asText()).isEqualTo("2001");
        assertThat(SaSameUtil.isValid(okEcho.path("sameToken").asText())).isTrue();

        // 2. 非法格式 X-Tenant-Id 匿名访问 /app/auth/boot-config -> 400 且未触达下游
        int authHitsBefore = AUTH_HITS.get();
        webTestClient.get()
                .uri("/app/auth/boot-config")
                .header(TENANT_HEADER, "../evil!tenant")
                .exchange()
                .expectStatus().isBadRequest();
        assertThat(AUTH_HITS.get()).isEqualTo(authHitsBefore);

        // 3. /admin/** 匿名访问携带 X-Tenant-Id -> 仍被网关剥离
        EntityExchangeResult<byte[]> adminAnonRes = webTestClient.get()
                .uri("/admin/auth/login-config")
                .header(TENANT_HEADER, "2001")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode adminAnonEcho = objectMapper.readTree(adminAnonRes.getResponseBody());
        assertThat(adminAnonEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(adminAnonEcho.path("tenantId").asText()).isEmpty();

        // 4. 微信 App 与 Apple 原生登录匿名访问放行至 cloud-auth 并透传 X-Tenant-Id + SA-SAME-TOKEN
        for (String loginPath : List.of("/app/auth/wx-app/login", "/app/auth/apple/login")) {
            EntityExchangeResult<byte[]> nativeRes = webTestClient.post()
                    .uri(loginPath)
                    .header(TENANT_HEADER, "2001")
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody().returnResult();
            JsonNode nativeEcho = objectMapper.readTree(nativeRes.getResponseBody());
            assertThat(nativeEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
            assertThat(nativeEcho.path("path").asText()).isEqualTo(loginPath);
            assertThat(nativeEcho.path("tenantId").asText()).isEqualTo("2001");
            assertThat(SaSameUtil.isValid(nativeEcho.path("sameToken").asText())).isTrue();
        }

        // 5. 匿名版本检查请求放行至 cloud-auth 并透传 X-Tenant-Id + SA-SAME-TOKEN
        EntityExchangeResult<byte[]> verRes = webTestClient.get()
                .uri("/app/auth/app-version/check?platform=IOS&versionCode=100")
                .header(TENANT_HEADER, "2001")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode verEcho = objectMapper.readTree(verRes.getResponseBody());
        assertThat(verEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(verEcho.path("path").asText()).isEqualTo("/app/auth/app-version/check");
        assertThat(verEcho.path("tenantId").asText()).isEqualTo("2001");
        assertThat(SaSameUtil.isValid(verEcho.path("sameToken").asText())).isTrue();
    }

    @Test
    @DisplayName("双登录体系隔离、受保护端点 401 拦截、登录态租户锁死与 dynamic-active-timeout 异构读取一致性")
    void shouldEnforceAuthIsolationTenantLockAndDynamicActiveTimeout() throws IOException {
        int authHitsBefore = AUTH_HITS.get();
        int sysHitsBefore = SYSTEM_HITS.get();

        // 1. /app/auth/logout 与 /app/member/profile 未携带 satoken-app -> 401 且零下游触达
        webTestClient.post()
                .uri("/app/auth/logout")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get()
                .uri("/app/member/profile")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get()
                .uri("/admin/ext/member/users/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(AUTH_HITS.get()).isEqualTo(authHitsBefore);
        assertThat(SYSTEM_HITS.get()).isEqualTo(sysHitsBefore);

        // 2. 签发异构会话：C 端 satoken-app（7d / -1）与管理端 satoken-admin（24h / 30m）
        String appToken = mintAppToken("2001_50001", "50001", "2001");
        String adminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));

        StpLogic appLogic = SaTokenGatewayFilter.getOrCreateStpLogic(APP_LOGIN_TYPE);
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        assertThat(appLogic.getTokenTimeout(appToken)).isGreaterThan(86400L * 6);
        assertThat(appLogic.getTokenActiveTimeoutByToken(appToken)).isEqualTo(-1L);
        assertThat(adminLogic.getTokenActiveTimeoutByToken(adminToken)).isBetween(1L, 1800L);

        // 3. 登录态防伪造覆盖：satoken-app 归属 2001 伪造 X-Tenant-Id: 9999 仍被强制锁死为 2001
        EntityExchangeResult<byte[]> profileRes = webTestClient.get()
                .uri("/app/member/profile")
                .header(APP_TOKEN_HEADER, appToken)
                .header(TENANT_HEADER, "9999")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode profileEcho = objectMapper.readTree(profileRes.getResponseBody());
        assertThat(profileEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(profileEcho.path("tenantId").asText()).isEqualTo("2001");
        assertThat(profileEcho.path("userId").asText()).isEqualTo("50001");
        assertThat(SaSameUtil.isValid(profileEcho.path("sameToken").asText())).isTrue();

        // 4. satoken-admin 无法访问 /app/member/**（双体系物理隔离）
        webTestClient.get()
                .uri("/app/member/profile")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);

        // 5. satoken-admin 正常访问 /admin/ext/member/users/page（转发至 cloud-system）
        EntityExchangeResult<byte[]> adminRes = webTestClient.get()
                .uri("/admin/ext/member/users/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode adminEcho = objectMapper.readTree(adminRes.getResponseBody());
        assertThat(adminEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
    }

    private String mintAppToken(String loginId, String userId, String tenantId) {
        StpLogic appLogic = SaTokenGatewayFilter.getOrCreateStpLogic(APP_LOGIN_TYPE);
        SaLoginParameter param = new SaLoginParameter()
                .setTimeout(604800L)
                .setActiveTimeout(-1L);
        String token = appLogic.createLoginSession(loginId, param);
        mintedAppLoginIds.add(loginId);
        appLogic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", List.of()
        ));
        return token;
    }

    private String mintAdminToken(String loginId, String userId, String tenantId, List<String> roles) {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        String token = adminLogic.createLoginSession(loginId);
        mintedAdminLoginIds.add(loginId);
        adminLogic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", roles
        ));
        return token;
    }

    private static HttpServer startStubServer(String serviceId, AtomicInteger counter) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> handleStub(exchange, serviceId, counter));
        server.start();
        return server;
    }

    private static void handleStub(HttpExchange exchange, String serviceId, AtomicInteger counter) throws IOException {
        counter.incrementAndGet();
        Headers reqHeaders = exchange.getRequestHeaders();
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("code", "200");
        payload.put("service", serviceId);
        payload.put("path", exchange.getRequestURI().getPath());
        payload.put("sameToken", safeHeader(reqHeaders, SAME_TOKEN_HEADER));
        payload.put("userId", safeHeader(reqHeaders, USER_HEADER));
        payload.put("tenantId", safeHeader(reqHeaders, TENANT_HEADER));

        byte[] bytes = STUB_MAPPER.writeValueAsBytes(payload);
        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String safeHeader(Headers headers, String name) {
        String value = headers.getFirst(name);
        return value == null ? "" : value;
    }
}
