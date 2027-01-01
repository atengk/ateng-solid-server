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
import org.springframework.cloud.gateway.route.Route;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-job} Cloud 网关双路由优先级（{@code solid-ext-job-stream} order {@code -10}/1800s 与
 * {@code solid-ext-job} order {@code 0}/60s）、静态控制台 {@code anonymous-only-paths} 身份头清洗、
 * 控制面 {@code /api/v1/**} 未登录 {@code 401} 硬拦、独立租户头 {@code X-Ateng-Job-Tenant: global}
 * 避开宿主 {@code X-Tenant-Id} BIGINT 校验以及实时日志 SSE 零缓冲透传集成测试。
 *
 * @author Ateng
 * @since 2027-01-01
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtJobRouteIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtJobRouteIntegrationTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String JOB_TENANT_HEADER = "X-Ateng-Job-Tenant";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_HEADER = "X-User-Id";
    private static final String TENANT_HEADER = "X-Tenant-Id";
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
    private RouteLocator routeLocator;

    private final List<String> mintedAdminLoginIds = new ArrayList<>();

    @BeforeAll
    static void startSystemStub() throws IOException {
        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", CloudGatewayExtJobRouteIntegrationTest::handleStubRequest);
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
        for (String loginId : mintedAdminLoginIds) {
            try {
                adminLogic.logout(loginId);
            } catch (RuntimeException ex) {
                log.warn("测试清理网关管理端会话失败: loginId={}", loginId, ex);
            }
        }
        mintedAdminLoginIds.clear();
    }

    @Test
    @DisplayName("应当按优先级命中双路由、拦截未登录控制面 API、清洗静态资产身份头并透传 X-Ateng-Job-Tenant 与 SSE 日志流")
    void shouldProtectAndRouteExtJobRequests() throws IOException {
        // 1. 校验双路由优先级与超时配置
        Route streamRoute = matchFirstRoute(MockServerWebExchange.from(
                MockServerHttpRequest.get("/admin/ext/job/console/ateng-job/api/v1/executions/exec-1/logs/stream")));
        assertThat(streamRoute).isNotNull();
        assertThat(streamRoute.getId()).isEqualTo("solid-ext-job-stream");
        assertThat(streamRoute.getOrder()).isEqualTo(-10);
        assertThat(streamRoute.getMetadata()).containsEntry("response-timeout", 1800000);

        Route standardRoute = matchFirstRoute(MockServerWebExchange.from(
                MockServerHttpRequest.get("/admin/ext/job/console/ateng-job/api/v1/bootstrap")));
        assertThat(standardRoute).isNotNull();
        assertThat(standardRoute.getId()).isEqualTo("solid-ext-job");
        assertThat(standardRoute.getOrder()).isZero();
        assertThat(standardRoute.getMetadata()).containsEntry("response-timeout", 60000);

        // 2. 未登录访问 /meta 与控制台 /api/v1/** 均被网关拦截返回 401，下游零命中
        int hitsBeforeUnauth = DOWNSTREAM_HITS.get();
        webTestClient.get().uri("/admin/ext/job/meta")
                .exchange().expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get().uri("/admin/ext/job/console/ateng-job/api/v1/bootstrap")
                .exchange().expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get().uri("/admin/ext/job/console/ateng-job/api/v1/executions/exec-1/logs/stream")
                .exchange().expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(DOWNSTREAM_HITS.get()).isEqualTo(hitsBeforeUnauth);

        // 3. 控制台静态资产命中 anonymous-only-paths：放行并清洗全部身份头，同时签发 SA-SAME-TOKEN
        String adminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        EntityExchangeResult<byte[]> staticResult = webTestClient.get()
                .uri("/admin/ext/job/console/ateng-job/index.html")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(USER_HEADER, "9999")
                .header(TENANT_HEADER, "8888")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode staticEcho = objectMapper.readTree(staticResult.getResponseBody());
        assertThat(staticEcho.path("path").asText()).isEqualTo("/admin/ext/job/console/ateng-job/index.html");
        assertThat(SaSameUtil.isValid(staticEcho.path("sameToken").asText())).isTrue();
        assertThat(staticEcho.path("userId").asText()).isEmpty();
        assertThat(staticEcho.path("tenantId").asText()).isEmpty();

        // 4. 携带 satoken-admin + X-Ateng-Job-Tenant: global 访问 /api/v1/bootstrap：
        //    不触发宿主 X-Tenant-Id BIGINT 拦截，正常透传管理端身份头、SA-SAME-TOKEN 与 X-Ateng-Job-Tenant
        EntityExchangeResult<byte[]> apiResult = webTestClient.get()
                .uri("/admin/ext/job/console/ateng-job/api/v1/bootstrap")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(JOB_TENANT_HEADER, "global")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode apiEcho = objectMapper.readTree(apiResult.getResponseBody());
        assertThat(apiEcho.path("path").asText()).isEqualTo("/admin/ext/job/console/ateng-job/api/v1/bootstrap");
        assertThat(apiEcho.path("userId").asText()).isEqualTo("1");
        assertThat(apiEcho.path("tenantId").asText()).isEqualTo("0");
        assertThat(apiEcho.path("jobTenant").asText()).isEqualTo("global");
        assertThat(SaSameUtil.isValid(apiEcho.path("sameToken").asText())).isTrue();

        // 5. SSE 执行日志流零缓冲直通
        EntityExchangeResult<byte[]> sseResult = webTestClient.get()
                .uri("/admin/ext/job/console/ateng-job/api/v1/executions/exec-1/logs/stream")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(JOB_TENANT_HEADER, "default")
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueMatches(HttpHeaders.CONTENT_TYPE, "^text/event-stream.*")
                .expectHeader().valueEquals("X-Accel-Buffering", "no")
                .expectBody().returnResult();
        String sseBody = new String(
                sseResult.getResponseBody() != null ? sseResult.getResponseBody() : new byte[0],
                StandardCharsets.UTF_8
        );
        assertThat(sseBody).contains("event: log\n").contains("event: end\n");
    }

    private Route matchFirstRoute(MockServerWebExchange exchange) {
        return routeLocator.getRoutes()
                .filterWhen(route -> Mono.from(route.getPredicate().apply(exchange)))
                .next()
                .block();
    }

    private String mintAdminToken(String loginId, String userId, String tenantId, List<String> roles) {
        StpLogic logic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        String token = logic.createLoginSession(loginId);
        mintedAdminLoginIds.add(loginId);
        logic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", roles
        ));
        return token;
    }

    private static void handleStubRequest(HttpExchange exchange) throws IOException {
        DOWNSTREAM_HITS.incrementAndGet();
        Headers reqHeaders = exchange.getRequestHeaders();
        String path = exchange.getRequestURI().getPath();

        if (path.endsWith("/logs/stream")) {
            exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, "text/event-stream;charset=UTF-8");
            exchange.getResponseHeaders().set("X-Accel-Buffering", "no");
            exchange.getResponseHeaders().set(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, no-transform");
            exchange.sendResponseHeaders(HttpStatus.OK.value(), 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("event: log\ndata: {\"seq\":1,\"message\":\"gw-ok\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.write("event: end\ndata: {\"status\":\"SUCCEEDED\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            return;
        }

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("service", SYSTEM_SERVICE_ID);
        payload.put("path", path);
        payload.put("sameToken", safeHeader(reqHeaders, SAME_TOKEN_HEADER));
        payload.put("userId", safeHeader(reqHeaders, USER_HEADER));
        payload.put("tenantId", safeHeader(reqHeaders, TENANT_HEADER));
        payload.put("jobTenant", safeHeader(reqHeaders, JOB_TENANT_HEADER));

        byte[] bytes = STUB_MAPPER.writeValueAsBytes(payload);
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
}
