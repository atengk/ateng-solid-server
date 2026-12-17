package io.github.atengk.solid.cloud.gateway;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.cloud.gateway.constant.GatewayConstants;
import io.github.atengk.cloud.gateway.filter.SaTokenGatewayFilter;
import io.github.atengk.cloud.gateway.sign.signer.HmacSha256GatewaySigner;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-i18n} Cloud 网关双路由分流、匿名防伪造头、登录态透传、{@code ETag}/{@code 304}
 * 与 {@code C23} 跳过响应加签/加密正反对照集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtI18nRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtI18nRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_HEADER = "X-User-Id";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";
    private static final String SIGN_APP_ID = "i18n-contract-app";
    private static final String SIGN_SECRET = "TestI18nGatewaySignSecretKey2026";
    private static final String EXPECTED_ETAG = "\"i18n-etag-v1\"";
    private static final String EXPECTED_VARY = "Accept-Language, X-Locale, satoken-admin, X-Tenant-Id";
    private static final String EXPECTED_CACHE_CONTROL = "private, no-cache";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger SYSTEM_HITS = new AtomicInteger(0);

    private static HttpServer systemStubServer;
    private static int systemStubPort;
    private static String serverPrivateKeyBase64;
    private static String clientPublicKeyBase64;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RouteDefinitionLocator routeDefinitionLocator;

    private final List<String> mintedLoginIds = new ArrayList<>();

    @BeforeAll
    static void startDownstreamStubAndGenerateKeys() throws IOException, NoSuchAlgorithmException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair serverPair = kpg.generateKeyPair();
        KeyPair clientPair = kpg.generateKeyPair();
        serverPrivateKeyBase64 = Base64.getEncoder().encodeToString(serverPair.getPrivate().getEncoded());
        clientPublicKeyBase64 = Base64.getEncoder().encodeToString(clientPair.getPublic().getEncoded());

        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", CloudGatewayExtI18nRouteIntegrationTest::handleStubRequest);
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
    static void configureDiscoveryCryptoAndSign(DynamicPropertyRegistry registry) {
        Supplier<Object> systemUri = () -> "http://127.0.0.1:" + systemStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + SYSTEM_SERVICE_ID + "[0].uri", systemUri);

        // 同时开启 Crypto 与 Sign，并在非排除探测路由对比 200（加密+加签）与 304（[C23] 双跳过）
        registry.add("ateng.cloud.gateway.crypto.enabled", () -> true);
        registry.add("ateng.cloud.gateway.crypto.decrypt-enabled", () -> false);
        registry.add("ateng.cloud.gateway.crypto.encrypt-enabled", () -> true);
        registry.add("ateng.cloud.gateway.crypto.required", () -> false);
        registry.add("ateng.cloud.gateway.crypto.algorithm", () -> "RSA_AES_GCM");
        registry.add("ateng.cloud.gateway.crypto.response-key-mode", () -> "CLIENT_PUBLIC_KEY");
        registry.add("ateng.cloud.gateway.crypto.include-paths[0]", () -> "/public/ext/i18n/**");
        registry.add("ateng.cloud.gateway.crypto.include-paths[1]", () -> "/admin/ext/i18n/**");
        registry.add("ateng.cloud.gateway.crypto.server-private-key", () -> serverPrivateKeyBase64);
        registry.add("ateng.cloud.gateway.crypto.client-public-key", () -> clientPublicKeyBase64);

        registry.add("ateng.cloud.gateway.sign.enabled", () -> true);
        registry.add("ateng.cloud.gateway.sign.sign-response", () -> true);
        registry.add("ateng.cloud.gateway.sign.algorithm", () -> "HMAC_SHA256");
        registry.add("ateng.cloud.gateway.sign.app-id", () -> SIGN_APP_ID);
        registry.add("ateng.cloud.gateway.sign.secret-key", () -> SIGN_SECRET);
        registry.add("ateng.cloud.gateway.sign.include-paths[0]", () -> "/public/ext/i18n/**");
        registry.add("ateng.cloud.gateway.sign.include-paths[1]", () -> "/admin/ext/i18n/signed-probe/**");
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
    @DisplayName("双路由分流、公开匿名防伪造、公开登录态透传、304 穿透与 C23 响应加签/加密跳过正反对照")
    void shouldEnforceDualRoutingAnonymousDefenseAuthForwardAndC23NotModifiedBypass() throws IOException {
        // 1. 验证双独立路由生效与管理路由未登录拦截 401
        List<RouteDefinition> routes = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routes).isNotNull();
        RouteDefinition publicRoute = routes.stream()
                .filter(r -> "solid-ext-i18n-public".equals(r.getId()))
                .findFirst()
                .orElse(null);
        RouteDefinition adminRoute = routes.stream()
                .filter(r -> "solid-ext-i18n".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(publicRoute).isNotNull();
        assertThat(publicRoute.getOrder()).isEqualTo(-10);
        assertThat(publicRoute.getMetadata()).containsEntry("response-timeout", 15000);
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getOrder()).isZero();
        assertThat(adminRoute.getMetadata()).containsEntry("response-timeout", 30000);

        int hitsBefore = SYSTEM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/i18n/messages/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(SYSTEM_HITS.get()).isEqualTo(hitsBefore);

        String tenantToken = mintAdminToken("200_2001", "2001", "200", List.of("tenant_admin"));
        webTestClient.get()
                .uri("/admin/ext/i18n/messages/page")
                .header(ADMIN_TOKEN_HEADER, tenantToken)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Encrypt-Key")
                .expectHeader().exists("X-Encrypt-Iv");

        // 2. 公开端匿名防伪造头且彻底豁免加解密与验签
        EntityExchangeResult<byte[]> anonLangRes = webTestClient.get()
                .uri("/public/ext/i18n/languages")
                .header(TENANT_HEADER, "9999")
                .header(USER_HEADER, "8888")
                .header("X-Locale", "en-US")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("X-Encrypt-Key")
                .expectHeader().doesNotExist(GatewayConstants.X_SIGNATURE)
                .expectBody().returnResult();
        JsonNode anonLangEcho = objectMapper.readTree(anonLangRes.getResponseBody());
        assertThat(anonLangEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(anonLangEcho.path("tenantId").asText()).isEmpty();
        assertThat(anonLangEcho.path("userId").asText()).isEmpty();
        assertThat(anonLangEcho.path("xLocale").asText()).isEqualTo("en-US");
        assertThat(SaSameUtil.isValid(anonLangEcho.path("sameToken").asText())).isTrue();

        EntityExchangeResult<byte[]> anonBundleRes = webTestClient.get()
                .uri("/public/ext/i18n/bundle?lang=en-US")
                .header(TENANT_HEADER, "9999")
                .header(USER_HEADER, "8888")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("X-Encrypt-Key")
                .expectHeader().doesNotExist(GatewayConstants.X_SIGNATURE)
                .expectBody().returnResult();
        JsonNode anonBundleEcho = objectMapper.readTree(anonBundleRes.getResponseBody());
        assertThat(anonBundleEcho.path("tenantId").asText()).isEmpty();
        assertThat(anonBundleEcho.path("userId").asText()).isEmpty();

        // 3. 公开端处于 exclude-paths（非 anonymous-only-paths）：已登录携带真实用户/租户身份透传，且支持超管合法观察切换
        EntityExchangeResult<byte[]> authedBundleRes = webTestClient.get()
                .uri("/public/ext/i18n/bundle?lang=en-US")
                .header(ADMIN_TOKEN_HEADER, tenantToken)
                .header(TENANT_HEADER, "9999")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("X-Encrypt-Key")
                .expectHeader().doesNotExist(GatewayConstants.X_SIGNATURE)
                .expectBody().returnResult();
        JsonNode authedBundleEcho = objectMapper.readTree(authedBundleRes.getResponseBody());
        assertThat(authedBundleEcho.path("userId").asText()).isEqualTo("2001");
        assertThat(authedBundleEcho.path("tenantId").asText()).isEqualTo("200");
        assertThat(SaSameUtil.isValid(authedBundleEcho.path("sameToken").asText())).isTrue();

        String superAdminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        EntityExchangeResult<byte[]> superObsBundleRes = webTestClient.get()
                .uri("/public/ext/i18n/bundle?lang=en-US")
                .header(ADMIN_TOKEN_HEADER, superAdminToken)
                .header(TENANT_HEADER, "200")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode superObsEcho = objectMapper.readTree(superObsBundleRes.getResponseBody());
        assertThat(superObsEcho.path("userId").asText()).isEqualTo("1");
        assertThat(superObsEcho.path("tenantId").asText()).isEqualTo("200");

        // 4. 公开端 304 Not Modified 与 ETag/Cache-Control/Vary 零干扰穿透
        EntityExchangeResult<byte[]> public304Res = webTestClient.get()
                .uri("/public/ext/i18n/bundle?lang=en-US")
                .header(HttpHeaders.IF_NONE_MATCH, EXPECTED_ETAG)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.NOT_MODIFIED)
                .expectHeader().valueEquals(HttpHeaders.ETAG, EXPECTED_ETAG)
                .expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, EXPECTED_CACHE_CONTROL)
                .expectHeader().valueEquals(HttpHeaders.VARY, EXPECTED_VARY)
                .expectHeader().valueEquals("X-I18n-Locale", "en-US")
                .expectHeader().doesNotExist("X-Encrypt-Key")
                .expectHeader().doesNotExist(GatewayConstants.X_SIGNATURE)
                .expectBody().returnResult();
        assertThat(public304Res.getResponseBody()).isNullOrEmpty();

        // 5. [C23] 真实验签与加密管道下，非排除探测路径 200 加签加密 vs 304 跳过加签与加密正反对照
        HmacSha256GatewaySigner signer = new HmacSha256GatewaySigner();
        String ts1 = String.valueOf(System.currentTimeMillis());
        String nonce1 = "i18nNonceOk01";
        String sig1 = signer.sign("appId=" + SIGN_APP_ID + "&nonce=" + nonce1 + "&timestamp=" + ts1, SIGN_SECRET);
        webTestClient.get()
                .uri("/admin/ext/i18n/signed-probe/ok")
                .header(ADMIN_TOKEN_HEADER, superAdminToken)
                .header(GatewayConstants.X_APP_ID, SIGN_APP_ID)
                .header(GatewayConstants.X_TIMESTAMP, ts1)
                .header(GatewayConstants.X_NONCE, nonce1)
                .header(GatewayConstants.X_SIGNATURE, sig1)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Encrypt-Key")
                .expectHeader().exists("X-Encrypt-Iv")
                .expectHeader().exists(GatewayConstants.X_SIGNATURE);

        String ts2 = String.valueOf(System.currentTimeMillis());
        String nonce2 = "i18nNonce30402";
        String sig2 = signer.sign("appId=" + SIGN_APP_ID + "&nonce=" + nonce2 + "&timestamp=" + ts2, SIGN_SECRET);
        EntityExchangeResult<byte[]> signed304Res = webTestClient.get()
                .uri("/admin/ext/i18n/signed-probe/not-modified")
                .header(ADMIN_TOKEN_HEADER, superAdminToken)
                .header(GatewayConstants.X_APP_ID, SIGN_APP_ID)
                .header(GatewayConstants.X_TIMESTAMP, ts2)
                .header(GatewayConstants.X_NONCE, nonce2)
                .header(GatewayConstants.X_SIGNATURE, sig2)
                .header(HttpHeaders.IF_NONE_MATCH, EXPECTED_ETAG)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.NOT_MODIFIED)
                .expectHeader().valueEquals(HttpHeaders.ETAG, EXPECTED_ETAG)
                .expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, EXPECTED_CACHE_CONTROL)
                .expectHeader().valueEquals(HttpHeaders.VARY, EXPECTED_VARY)
                .expectHeader().doesNotExist(GatewayConstants.X_SIGNATURE)
                .expectHeader().doesNotExist("X-Encrypt-Key")
                .expectHeader().doesNotExist("X-Encrypt-Iv")
                .expectBody().returnResult();
        assertThat(signed304Res.getResponseBody()).isNullOrEmpty();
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
        String path = exchange.getRequestURI().getPath();
        String ifNoneMatch = reqHeaders.getFirst(HttpHeaders.IF_NONE_MATCH);

        if ("/public/ext/i18n/bundle".equals(path) && EXPECTED_ETAG.equals(ifNoneMatch)) {
            writeNotModified(exchange);
            return;
        }
        if ("/admin/ext/i18n/signed-probe/not-modified".equals(path)) {
            writeNotModified(exchange);
            return;
        }

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("code", "200");
        payload.put("service", SYSTEM_SERVICE_ID);
        payload.put("path", path);
        payload.put("sameToken", safeHeader(reqHeaders, SAME_TOKEN_HEADER));
        payload.put("userId", safeHeader(reqHeaders, USER_HEADER));
        payload.put("tenantId", safeHeader(reqHeaders, TENANT_HEADER));
        payload.put("xLocale", safeHeader(reqHeaders, "X-Locale"));

        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        byte[] bytes = STUB_MAPPER.writeValueAsBytes(payload);
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void writeNotModified(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set(HttpHeaders.ETAG, EXPECTED_ETAG);
        exchange.getResponseHeaders().set(HttpHeaders.CACHE_CONTROL, EXPECTED_CACHE_CONTROL);
        exchange.getResponseHeaders().set(HttpHeaders.VARY, EXPECTED_VARY);
        exchange.getResponseHeaders().set("X-I18n-Locale", "en-US");
        exchange.sendResponseHeaders(HttpStatus.NOT_MODIFIED.value(), -1);
    }

    private static String safeHeader(Headers headers, String name) {
        String value = headers.getFirst(name);
        return value == null ? "" : value;
    }
}
