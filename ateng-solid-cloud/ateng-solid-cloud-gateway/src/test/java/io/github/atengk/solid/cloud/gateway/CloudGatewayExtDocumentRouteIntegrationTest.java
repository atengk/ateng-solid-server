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
 * {@code ext-document} Cloud 网关路由、未登录拦截 {@code 401} 与开启 {@code GatewayCryptoFilter} 响应加密下
 * {@code [C24]} 对 {@code application/pdf}、{@code .docx} 与内联 {@code image/png}/{@code image/webp}
 * 零缓冲加密直通穿透集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtDocumentRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtDocumentRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_HEADER = "X-User-Id";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";
    private static final String DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private static final byte[] SAMPLE_PDF_BYTES = "%PDF-1.7\n1 0 obj<<>>endobj\n%%EOF\n"
            .getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] SAMPLE_DOCX_BYTES = new byte[]{0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x06, 0x00};
    private static final byte[] SAMPLE_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
    };
    private static final byte[] SAMPLE_WEBP_BYTES = new byte[]{
            0x52, 0x49, 0x46, 0x46, 0x20, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50
    };

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger SYSTEM_HITS = new AtomicInteger(0);
    private static final AtomicReference<Map<String, String>> LAST_FORWARDED_HEADERS =
            new AtomicReference<>(Map.of());

    private static HttpServer systemStubServer;
    private static int systemStubPort;
    private static String serverPrivateKeyBase64;
    private static String clientPublicKeyBase64;

    @Autowired
    private WebTestClient webTestClient;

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
        systemStubServer.createContext("/", CloudGatewayExtDocumentRouteIntegrationTest::handleStubRequest);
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
        registry.add("ateng.cloud.gateway.crypto.include-paths[0]", () -> "/admin/ext/document/**");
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
    @DisplayName("/admin/ext/document/** 须拦截未登录 401、60s 路由生效、JSON 触发响应加密且 C24 二进制/内联栅格图像零篡改直通")
    void shouldProtectDocumentRouteEncryptJsonAndBypassBinaryAndInlineRasterImages() {
        List<RouteDefinition> routeDefinitions = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routeDefinitions).isNotNull();
        RouteDefinition docRoute = routeDefinitions.stream()
                .filter(r -> "solid-ext-document".equals(r.getId()))
                .findFirst()
                .orElse(null);
        assertThat(docRoute).isNotNull();
        assertThat(docRoute.getUri().toString()).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(docRoute.getOrder()).isZero();
        assertThat(docRoute.getMetadata()).containsEntry("response-timeout", 60000);

        // 1. 未登录访问控制端点与栅格定位图均拦截 401 且下游零命中
        int hitsBefore = SYSTEM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/document/capabilities")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get()
                .uri("/admin/ext/document/records/1/pages/1/image")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(SYSTEM_HITS.get()).isEqualTo(hitsBefore);

        String adminToken = mintAdminToken("1001_88", "88", "1001", List.of("tenant_user"));

        // 2. 正对照：JSON 响应必须被 GatewayCryptoFilter 加密且下游收到合法 SA-SAME-TOKEN 与身份头
        EntityExchangeResult<byte[]> jsonRes = webTestClient.get()
                .uri("/admin/ext/document/capabilities")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Encrypt-Key")
                .expectHeader().exists("X-Encrypt-Iv")
                .expectBody().returnResult();
        String encryptedText = new String(
                jsonRes.getResponseBody() != null ? jsonRes.getResponseBody() : new byte[0],
                StandardCharsets.UTF_8
        );
        assertThat(encryptedText).doesNotContain("pdfConvertAvailable");

        Map<String, String> forwarded = LAST_FORWARDED_HEADERS.get();
        assertThat(forwarded.get("userId")).isEqualTo("88");
        assertThat(forwarded.get("tenantId")).isEqualTo("1001");
        assertThat(SaSameUtil.isValid(forwarded.get("sameToken"))).isTrue();

        // 3. [C24] 穿透对照：PDF / DOCX / 内联 PNG / 内联 WEBP 必须原样透传且无加密响应头
        assertBinaryPassthrough(
                "/admin/ext/document/records/101/preview",
                adminToken,
                "application/pdf",
                SAMPLE_PDF_BYTES
        );
        assertBinaryPassthrough(
                "/admin/ext/document/records/102/preview",
                adminToken,
                DOCX_MIME,
                SAMPLE_DOCX_BYTES
        );
        assertBinaryPassthrough(
                "/admin/ext/document/records/101/pages/1/image",
                adminToken,
                "image/png",
                SAMPLE_PNG_BYTES
        );
        assertBinaryPassthrough(
                "/admin/ext/document/seals/201/image",
                adminToken,
                "image/webp",
                SAMPLE_WEBP_BYTES
        );
    }

    private void assertBinaryPassthrough(
            String uri,
            String adminToken,
            String expectedContentType,
            byte[] expectedBytes
    ) {
        EntityExchangeResult<byte[]> res = webTestClient.get()
                .uri(uri)
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueMatches("Content-Type", "^" + expectedContentType.replace("+", "\\+") + ".*")
                .expectHeader().doesNotExist("X-Encrypt-Key")
                .expectHeader().doesNotExist("X-Encrypt-Iv")
                .expectBody().returnResult();
        assertThat(res.getResponseBody()).containsExactly(expectedBytes);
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
        Map<String, String> captured = new LinkedHashMap<>();
        captured.put("sameToken", safeHeader(reqHeaders, SAME_TOKEN_HEADER));
        captured.put("userId", safeHeader(reqHeaders, USER_HEADER));
        captured.put("tenantId", safeHeader(reqHeaders, TENANT_HEADER));
        LAST_FORWARDED_HEADERS.set(captured);

        String path = exchange.getRequestURI().getPath();
        if ("/admin/ext/document/records/101/preview".equals(path)) {
            writeBytes(exchange, "application/pdf", "inline; filename=\"contract.pdf\"", SAMPLE_PDF_BYTES);
            return;
        }
        if ("/admin/ext/document/records/102/preview".equals(path)) {
            writeBytes(exchange, DOCX_MIME, "inline; filename=\"contract.docx\"", SAMPLE_DOCX_BYTES);
            return;
        }
        if ("/admin/ext/document/records/101/pages/1/image".equals(path)) {
            writeBytes(exchange, "image/png", "inline; filename=\"page-1.png\"", SAMPLE_PNG_BYTES);
            return;
        }
        if ("/admin/ext/document/seals/201/image".equals(path)) {
            writeBytes(exchange, "image/webp", "inline; filename=\"seal.webp\"", SAMPLE_WEBP_BYTES);
            return;
        }

        Map<String, Object> jsonPayload = new LinkedHashMap<>();
        jsonPayload.put("code", 200);
        jsonPayload.put("data", Map.of("pdfConvertAvailable", false, "service", SYSTEM_SERVICE_ID));
        writeBytes(exchange, "application/json;charset=UTF-8", null, STUB_MAPPER.writeValueAsBytes(jsonPayload));
    }

    private static void writeBytes(
            HttpExchange exchange,
            String contentType,
            String contentDisposition,
            byte[] body
    ) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        if (contentDisposition != null) {
            exchange.getResponseHeaders().set("Content-Disposition", contentDisposition);
        }
        exchange.sendResponseHeaders(HttpStatus.OK.value(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static String safeHeader(Headers headers, String name) {
        String value = headers.getFirst(name);
        return value == null ? "" : value;
    }
}
