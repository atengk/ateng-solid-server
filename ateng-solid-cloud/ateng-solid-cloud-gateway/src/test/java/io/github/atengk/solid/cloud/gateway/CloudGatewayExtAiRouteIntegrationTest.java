package io.github.atengk.solid.cloud.gateway;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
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
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-ai} Cloud 网关双路由优先级（{@code solid-ext-ai-stream} order {@code -10}/300s 与
 * {@code solid-ext-ai} order {@code 0}/60s）、未登录 {@code 401} 拦截、伪造租户头清洗，
 * 以及开启响应加密下 {@code [C25]} 对 {@code POST text/event-stream} 自动补全/透传防缓冲头与零缓冲分片直通集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtAiRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtAiRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_HEADER = "X-User-Id";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger SYSTEM_HITS = new AtomicInteger(0);
    private static final AtomicReference<CapturedDownstreamRequest> LAST_REQUEST = new AtomicReference<>();

    private static HttpServer systemStubServer;
    private static int systemStubPort;
    private static String serverPrivateKeyBase64;
    private static String clientPublicKeyBase64;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private RouteDefinitionLocator routeDefinitionLocator;

    @Autowired
    private RouteLocator routeLocator;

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
        systemStubServer.createContext("/", CloudGatewayExtAiRouteIntegrationTest::handleStubRequest);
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
    static void configureDiscoveryAndCrypto(DynamicPropertyRegistry registry) {
        Supplier<Object> systemUri = () -> "http://127.0.0.1:" + systemStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + SYSTEM_SERVICE_ID + "[0].uri", systemUri);
        registry.add("ateng.cloud.gateway.crypto.enabled", () -> true);
        registry.add("ateng.cloud.gateway.crypto.decrypt-enabled", () -> false);
        registry.add("ateng.cloud.gateway.crypto.encrypt-enabled", () -> true);
        registry.add("ateng.cloud.gateway.crypto.required", () -> false);
        registry.add("ateng.cloud.gateway.crypto.algorithm", () -> "RSA_AES_GCM");
        registry.add("ateng.cloud.gateway.crypto.response-key-mode", () -> "CLIENT_PUBLIC_KEY");
        registry.add("ateng.cloud.gateway.crypto.include-paths[0]", () -> "/admin/ext/ai/**");
        registry.add("ateng.cloud.gateway.crypto.server-private-key", () -> serverPrivateKeyBase64);
        registry.add("ateng.cloud.gateway.crypto.client-public-key", () -> clientPublicKeyBase64);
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
    @DisplayName("应当按优先级命中双路由、拦截未登录 401 并验证 C25 POST SSE 防缓冲头自动补全与零缓冲透传")
    void shouldRouteDualPrioritiesEnforce401AndApplyC25SseAntiBuffering() {
        // 1. 路由定义与运行时优先级匹配验证
        List<RouteDefinition> definitions = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(definitions).isNotNull();

        RouteDefinition streamDef = definitions.stream()
                .filter(r -> "solid-ext-ai-stream".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(streamDef).isNotNull();
        assertThat(streamDef.getOrder()).isEqualTo(-10);
        assertThat(streamDef.getMetadata()).containsEntry("response-timeout", 300000);

        RouteDefinition aiDef = definitions.stream()
                .filter(r -> "solid-ext-ai".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(aiDef).isNotNull();
        assertThat(aiDef.getOrder()).isZero();
        assertThat(aiDef.getMetadata()).containsEntry("response-timeout", 60000);

        Route matchedStreamRoute = matchFirstRoute(
                MockServerWebExchange.from(MockServerHttpRequest.post("/admin/ext/ai/chat/stream"))
        );
        assertThat(matchedStreamRoute).isNotNull();
        assertThat(matchedStreamRoute.getId()).isEqualTo("solid-ext-ai-stream");
        assertThat(matchedStreamRoute.getOrder()).isEqualTo(-10);
        assertThat(matchedStreamRoute.getMetadata()).containsEntry("response-timeout", 300000);

        Route matchedStandardRoute = matchFirstRoute(
                MockServerWebExchange.from(MockServerHttpRequest.get("/admin/ext/ai/models/page"))
        );
        assertThat(matchedStandardRoute).isNotNull();
        assertThat(matchedStandardRoute.getId()).isEqualTo("solid-ext-ai");
        assertThat(matchedStandardRoute.getOrder()).isZero();
        assertThat(matchedStandardRoute.getMetadata()).containsEntry("response-timeout", 60000);

        // 2. 未携带管理端会话访问管理与流式端点必须均被拦截返回 401 且下游零命中
        int hitsBeforeUnauth = SYSTEM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/ai/models/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.post()
                .uri("/admin/ext/ai/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"assistantCode\":\"default\",\"message\":\"ping\"}")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(SYSTEM_HITS.get()).isEqualTo(hitsBeforeUnauth);

        // 3. 正对照：普通 JSON 接口命中 solid-ext-ai 且触发响应加密，并清洗外部伪造租户头
        String adminToken = mintAdminToken("1001_88", "88", "1001", List.of("tenant_user"));
        EntityExchangeResult<byte[]> jsonResult = webTestClient.get()
                .uri("/admin/ext/ai/models/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(TENANT_HEADER, "9999")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Encrypt-Key")
                .expectHeader().exists("X-Encrypt-Iv")
                .expectBody().returnResult();
        String encryptedJson = new String(
                jsonResult.getResponseBody() != null ? jsonResult.getResponseBody() : new byte[0],
                StandardCharsets.UTF_8
        );
        assertThat(encryptedJson).doesNotContain("gpt-mock");

        CapturedDownstreamRequest jsonCaptured = LAST_REQUEST.get();
        assertThat(jsonCaptured).isNotNull();
        assertThat(jsonCaptured.method()).isEqualTo("GET");
        assertThat(jsonCaptured.path()).isEqualTo("/admin/ext/ai/models/page");
        assertThat(jsonCaptured.userId()).isEqualTo("88");
        assertThat(jsonCaptured.tenantId()).isEqualTo("1001");
        assertThat(SaSameUtil.isValid(jsonCaptured.sameToken())).isTrue();

        // 4. [C25] POST text/event-stream：下游未显式写防缓冲头时自动补全，并绕过加密零缓冲直通全部分片
        String chatPayload = "{\"assistantCode\":\"default\",\"message\":\"hello c25\"}";
        EntityExchangeResult<byte[]> sseAutoHeaderResult = webTestClient.post()
                .uri("/admin/ext/ai/chat/stream")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(TENANT_HEADER, "9999")
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(chatPayload)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueMatches(HttpHeaders.CONTENT_TYPE, "^text/event-stream.*")
                .expectHeader().valueEquals("X-Accel-Buffering", "no")
                .expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
                .expectHeader().doesNotExist("X-Encrypt-Key")
                .expectHeader().doesNotExist("X-Encrypt-Iv")
                .expectBody().returnResult();
        String sseBody = new String(
                sseAutoHeaderResult.getResponseBody() != null ? sseAutoHeaderResult.getResponseBody() : new byte[0],
                StandardCharsets.UTF_8
        );
        assertThat(sseBody)
                .contains("event: meta\n")
                .contains("event: reasoning\n")
                .contains("event: text\n")
                .contains("event: done\n");

        CapturedDownstreamRequest sseCaptured = LAST_REQUEST.get();
        assertThat(sseCaptured).isNotNull();
        assertThat(sseCaptured.method()).isEqualTo("POST");
        assertThat(sseCaptured.path()).isEqualTo("/admin/ext/ai/chat/stream");
        assertThat(sseCaptured.body()).isEqualTo(chatPayload);
        assertThat(sseCaptured.userId()).isEqualTo("88");
        assertThat(sseCaptured.tenantId()).isEqualTo("1001");
        assertThat(SaSameUtil.isValid(sseCaptured.sameToken())).isTrue();

        // 5. [C25] 下游已显式设置防缓冲头时应当原样透传而非覆写
        EntityExchangeResult<byte[]> ssePreserveResult = webTestClient.post()
                .uri("/admin/ext/ai/chat/stream?preserveHeaders=true")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(chatPayload)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueMatches(HttpHeaders.CONTENT_TYPE, "^text/event-stream.*")
                .expectHeader().valueEquals("X-Accel-Buffering", "no")
                .expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate")
                .expectHeader().doesNotExist("X-Encrypt-Key")
                .expectHeader().doesNotExist("X-Encrypt-Iv")
                .expectBody().returnResult();
        assertThat(new String(
                ssePreserveResult.getResponseBody() != null ? ssePreserveResult.getResponseBody() : new byte[0],
                StandardCharsets.UTF_8
        )).contains("event: done\n");
    }

    private Route matchFirstRoute(MockServerWebExchange exchange) {
        return routeLocator.getRoutes()
                .filterWhen(route -> Mono.from(route.getPredicate().apply(exchange)))
                .next()
                .block();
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
        byte[] requestBytes = exchange.getRequestBody().readAllBytes();
        Headers reqHeaders = exchange.getRequestHeaders();
        LAST_REQUEST.set(new CapturedDownstreamRequest(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                new String(requestBytes, StandardCharsets.UTF_8),
                safeHeader(reqHeaders, SAME_TOKEN_HEADER),
                safeHeader(reqHeaders, USER_HEADER),
                safeHeader(reqHeaders, TENANT_HEADER)
        ));

        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getRawQuery();
        if ("/admin/ext/ai/chat/stream".equals(path)) {
            Headers respHeaders = exchange.getResponseHeaders();
            respHeaders.set(HttpHeaders.CONTENT_TYPE, "text/event-stream;charset=UTF-8");
            if (query != null && query.contains("preserveHeaders=true")) {
                respHeaders.set("X-Accel-Buffering", "no");
                respHeaders.set(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate");
            }
            exchange.sendResponseHeaders(HttpStatus.OK.value(), 0);
            List<String> frames = List.of(
                    "event: meta\ndata: {\"streamId\":\"s-1\"}\n\n",
                    "event: reasoning\ndata: {\"delta\":\"think\"}\n\n",
                    "event: text\ndata: {\"delta\":\"ok\"}\n\n",
                    "event: done\ndata: {\"status\":\"COMPLETED\"}\n\n"
            );
            try (OutputStream out = exchange.getResponseBody()) {
                for (String frame : frames) {
                    out.write(frame.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            }
            return;
        }

        Map<String, Object> jsonPayload = new LinkedHashMap<>();
        jsonPayload.put("code", 200);
        jsonPayload.put("data", Map.of("modelCode", "gpt-mock", "service", SYSTEM_SERVICE_ID));
        byte[] bytes = STUB_MAPPER.writeValueAsBytes(jsonPayload);
        exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String safeHeader(Headers headers, String name) {
        String value = headers.getFirst(name);
        return value == null ? "" : value;
    }

    private record CapturedDownstreamRequest(
            String method,
            String path,
            String body,
            String sameToken,
            String userId,
            String tenantId
    ) {
    }
}
