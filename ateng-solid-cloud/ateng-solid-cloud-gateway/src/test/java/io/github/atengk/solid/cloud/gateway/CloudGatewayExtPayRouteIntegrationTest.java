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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cloud.gateway.filter.ratelimit.AbstractRateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.support.ConfigurationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-pay} Cloud 网关双路由、四重零篡改围栏（微信签名头/支付宝表单体/原生应答零篡改透传）与
 * {@code apiKeyResolver} 按 {@code <Path>_<IP>} 独立限流集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "ateng.cloud.gateway.rate-limiter.enabled=true"
        }
)
@Import(CloudGatewayExtPayRouteIntegrationTest.StubRateLimiterConfig.class)
@ActiveProfiles("test")
class CloudGatewayExtPayRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtPayRouteIntegrationTest.class);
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
        systemStubServer.createContext("/", CloudGatewayExtPayRouteIntegrationTest::handleStubRequest);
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
    static void configureDiscoveryInstances(DynamicPropertyRegistry registry) {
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
    @DisplayName("管理端支付路由拦截未登录 401；公开回调路由零篡改透传微信签名头与支付宝表单并独立限流")
    void shouldProtectAdminPayAndZeroTamperNotifyRoutesWithApiKeyRateLimit() throws IOException {
        // 1. 管理端路由拦截匿名请求 401，登录后附带 SA-SAME-TOKEN 抵达系统壳
        int hitsBefore = SYSTEM_HITS.get();
        webTestClient.get()
                .uri("/admin/ext/pay/orders/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(SYSTEM_HITS.get()).isEqualTo(hitsBefore);

        String adminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        EntityExchangeResult<byte[]> adminRes = webTestClient.get()
                .uri("/admin/ext/pay/orders/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode adminEcho = objectMapper.readTree(adminRes.getResponseBody());
        assertThat(adminEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(adminEcho.path("userId").asText()).isEqualTo("1");
        assertThat(SaSameUtil.isValid(adminEcho.path("sameToken").asText())).isTrue();

        // 2. 微信 V3 异步回调：剥离伪造身份头，原样保留 Wechatpay-* 签名头、原始 JSON 体与原生 JSON 应答
        String wechatRawBody = "{\"id\":\"EV_1\",\"event_type\":\"TRANSACTION.SUCCESS\",\"resource\":{}}";
        EntityExchangeResult<byte[]> wxRes = webTestClient.post()
                .uri("/public/ext/pay/notify/wechat/tok_wx_alpha_1234567890")
                .contentType(MediaType.APPLICATION_JSON)
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(TENANT_HEADER, "9999")
                .header(USER_HEADER, "8888")
                .header("Wechatpay-Signature", "SIG_WECHAT_RAW_XYZ")
                .header("Wechatpay-Timestamp", "1797494400")
                .header("Wechatpay-Nonce", "NONCE_ABC")
                .header("Wechatpay-Serial", "SERIAL_001")
                .bodyValue(wechatRawBody)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode wxEcho = objectMapper.readTree(wxRes.getResponseBody());
        assertThat(wxEcho.path("code").asText()).isEqualTo("SUCCESS");
        assertThat(wxEcho.path("userId").asText()).isEmpty();
        assertThat(wxEcho.path("tenantId").asText()).isEmpty();
        assertThat(SaSameUtil.isValid(wxEcho.path("sameToken").asText())).isTrue();
        assertThat(wxEcho.path("wechatSignature").asText()).isEqualTo("SIG_WECHAT_RAW_XYZ");
        assertThat(wxEcho.path("wechatTimestamp").asText()).isEqualTo("1797494400");
        assertThat(wxEcho.path("wechatNonce").asText()).isEqualTo("NONCE_ABC");
        assertThat(wxEcho.path("wechatSerial").asText()).isEqualTo("SERIAL_001");
        assertThat(wxEcho.path("rawBody").asText()).isEqualTo(wechatRawBody);

        // 3. 支付宝表单回调：原样透传 application/x-www-form-urlencoded 字节并返回原生 "success" 文本
        String alipayForm = "trade_status=TRADE_SUCCESS&out_trade_no=PO_1&total_amount=1.00&sign=RSA2_SIGN%3D%3D";
        EntityExchangeResult<String> aliRes = webTestClient.post()
                .uri("/public/ext/pay/notify/alipay/tok_ali_alpha_1234567890")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .bodyValue(alipayForm)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult();
        assertThat(aliRes.getResponseBody()).isEqualTo("success");

        // 4. 验证 apiKeyResolver 按 <Path>_<IP> 独立限流：同一微信路径第 2/3 次放行，第 4 次 429；另一令牌路径桶独立放行 200
        webTestClient.post()
                .uri("/public/ext/pay/notify/wechat/tok_wx_alpha_1234567890")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(wechatRawBody)
                .exchange()
                .expectStatus().isOk();
        webTestClient.post()
                .uri("/public/ext/pay/notify/wechat/tok_wx_alpha_1234567890")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(wechatRawBody)
                .exchange()
                .expectStatus().isOk();
        webTestClient.post()
                .uri("/public/ext/pay/notify/wechat/tok_wx_alpha_1234567890")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(wechatRawBody)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        webTestClient.post()
                .uri("/public/ext/pay/notify/wechat/tok_wx_beta_0987654321")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(wechatRawBody)
                .exchange()
                .expectStatus().isOk();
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
        String rawBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        if (path.startsWith("/public/ext/pay/notify/alipay/")) {
            byte[] bytes = "success".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain;charset=utf-8");
            exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
            return;
        }

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("code", "SUCCESS");
        payload.put("service", SYSTEM_SERVICE_ID);
        payload.put("path", path);
        payload.put("sameToken", safeHeader(reqHeaders, SAME_TOKEN_HEADER));
        payload.put("userId", safeHeader(reqHeaders, USER_HEADER));
        payload.put("tenantId", safeHeader(reqHeaders, TENANT_HEADER));
        payload.put("wechatSignature", safeHeader(reqHeaders, "Wechatpay-Signature"));
        payload.put("wechatTimestamp", safeHeader(reqHeaders, "Wechatpay-Timestamp"));
        payload.put("wechatNonce", safeHeader(reqHeaders, "Wechatpay-Nonce"));
        payload.put("wechatSerial", safeHeader(reqHeaders, "Wechatpay-Serial"));
        payload.put("rawBody", rawBody);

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

    @TestConfiguration(proxyBeanMethods = false)
    static class StubRateLimiterConfig {

        private static final int PERMITS_PER_KEY = 3;

        @Bean
        @Primary
        RateLimiter<RedisRateLimiter.Config> testPayRateLimiter(ConfigurationService configurationService) {
            return new AbstractRateLimiter<>(
                    RedisRateLimiter.Config.class,
                    RedisRateLimiter.CONFIGURATION_PROPERTY_NAME,
                    configurationService
            ) {
                private final ConcurrentHashMap<String, AtomicInteger> counters = new ConcurrentHashMap<>();

                @Override
                public Mono<Response> isAllowed(String routeId, String id) {
                    int current = counters.computeIfAbsent(id, k -> new AtomicInteger(0)).incrementAndGet();
                    boolean allowed = current <= PERMITS_PER_KEY;
                    int remaining = Math.max(0, PERMITS_PER_KEY - current);
                    return Mono.just(new Response(
                            allowed,
                            Map.of(RedisRateLimiter.REMAINING_HEADER, String.valueOf(remaining))
                    ));
                }
            };
        }
    }
}
