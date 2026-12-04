package io.github.atengk.solid.cloud.gateway;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.spring.SaBeanInject;
import cn.dev33.satoken.spring.SaBeanRegister;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.cloud.gateway.autoconfigure.AtengGatewaySaTokenRedisAutoConfiguration;
import io.github.atengk.cloud.gateway.dao.ReactiveGatewaySaTokenRedisDao;
import io.github.atengk.cloud.gateway.filter.SaTokenGatewayFilter;
import io.github.atengk.cloud.gateway.properties.AtengGatewayProperties;
import io.github.atengk.cloud.gateway.spi.GatewayTenantSwitchValidator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@code ateng-solid-cloud-gateway} 边缘零信任网关离线响应式安全集成测试：
 * 覆盖静态保底路由转发、未登录 {@code 401} 拦截、白名单放行与 {@code SA-SAME-TOKEN} 注入、
 * {@code super_admin} 剔除 {@code "admin"} 切租户收敛、{@code globalcors} 单点跨域与去重、
 * {@code C9} 分布式 {@link ReactiveGatewaySaTokenRedisDao} 自动装配以及 {@code C10} 主端口无旁路端点。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewaySecurityAndObservabilityTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewaySecurityAndObservabilityTest.class);
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String USER_HEADER = "X-User-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final String ALLOWED_DEV_ORIGIN = "http://localhost:28000";
    private static final String EVIL_ORIGIN = "https://evil.example.com";
    private static final String AUTH_SERVICE_ID = "ateng-solid-cloud-auth";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";
    private static final String ACTUATOR_TOKEN_HEADER = "X-Actuator-Token";
    private static final String TEST_ACTUATOR_TOKEN = "test-c10-actuator-token";

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final AtomicInteger DOWNSTREAM_HITS = new AtomicInteger(0);
    private static HttpServer authStubServer;
    private static HttpServer systemStubServer;
    private static int authStubPort;
    private static int systemStubPort;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RouteDefinitionLocator routeDefinitionLocator;

    private final List<String> mintedLoginIds = new ArrayList<>();

    @BeforeAll
    static void startDownstreamStubs() throws IOException {
        authStubServer = startStubServer(AUTH_SERVICE_ID);
        systemStubServer = startStubServer(SYSTEM_SERVICE_ID);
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
    static void configureDiscoveryInstancesAndCors(DynamicPropertyRegistry registry) {
        Supplier<Object> authUri = () -> "http://127.0.0.1:" + authStubPort;
        Supplier<Object> systemUri = () -> "http://127.0.0.1:" + systemStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + AUTH_SERVICE_ID + "[0].uri", authUri);
        registry.add("spring.cloud.discovery.client.simple.instances." + SYSTEM_SERVICE_ID + "[0].uri", systemUri);
        registry.add("management.endpoints.web.exposure.include", () -> "health,info,prometheus,atengGateway");
        registry.add("ateng.boot.observability.security.token", () -> TEST_ACTUATOR_TOKEN);
        registry.add("spring.cloud.gateway.globalcors.add-to-simple-url-handler-mapping", () -> "true");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].allowed-origins[0]",
                () -> "http://localhost:28000");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].allowed-origins[1]",
                () -> "http://127.0.0.1:28000");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].allowed-methods[0]", () -> "GET");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].allowed-methods[1]", () -> "POST");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].allowed-methods[2]", () -> "OPTIONS");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].allowed-headers[0]", () -> "*");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].exposed-headers[0]",
                () -> "X-Trace-Id");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].exposed-headers[1]",
                () -> "Content-Disposition");
        registry.add("spring.cloud.gateway.globalcors.cors-configurations.[/**].allow-credentials", () -> "true");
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
    @DisplayName("应当确认纯响应式网关运行、零 GatewayTenantSwitchValidator SPI 且主端口不存在 C10 旁路")
    void shouldRunReactiveShellWithoutTenantSpiOrHyphenatedBypass() {
        assertThat(applicationContext.getBeansOfType(GatewayTenantSwitchValidator.class)).isEmpty();
        assertThat(applicationContext.containsBean("atengGatewayEndpointPathMapper")).isFalse();

        webTestClient.get()
                .uri("/actuator/health/readiness")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP")
                .jsonPath("$.components.readinessState.status").isEqualTo("UP")
                .jsonPath("$.components.dynamicDatasource").doesNotExist()
                .jsonPath("$.components.storage").doesNotExist();

        // 未携带运维 Token 访问非白名单端点受安全防线拦截，且持合法 Token 时仅存在驼峰端点、无短横线旁路
        webTestClient.get()
                .uri("/actuator/ateng-gateway")
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.get()
                .uri("/actuator/atengGateway")
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.get()
                .uri("/actuator/ateng-gateway")
                .header(ACTUATOR_TOKEN_HEADER, TEST_ACTUATOR_TOKEN)
                .exchange()
                .expectStatus().isNotFound();

        webTestClient.get()
                .uri("/actuator/atengGateway")
                .header(ACTUATOR_TOKEN_HEADER, TEST_ACTUATOR_TOKEN)
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    @DisplayName("应当拦截 /admin/** 未登录请求返回 401，并放行白名单路由且注入合法 SA-SAME-TOKEN 与防匿名租户伪造")
    void shouldRejectUnauthenticatedAdminAndInjectSameTokenOnWhitelistedRoutes() throws IOException {
        int hitsBeforeUnauth = DOWNSTREAM_HITS.get();
        webTestClient.get()
                .uri("/admin/auth/info")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get()
                .uri("/admin/system/user/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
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
        JsonNode extFileEcho = exchangeAndParseEcho(webTestClient.get()
                .uri("/admin/ext/file/page")
                .header(ADMIN_TOKEN_HEADER, adminToken));
        assertThat(extFileEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(extFileEcho.path("path").asText()).isEqualTo("/admin/ext/file/page");
        assertThat(SaSameUtil.isValid(extFileEcho.path("sameToken").asText())).isTrue();

        JsonNode loginEcho = exchangeAndParseEcho(webTestClient.post().uri("/admin/auth/login"));
        assertThat(loginEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(loginEcho.path("path").asText()).isEqualTo("/admin/auth/login");
        assertThat(SaSameUtil.isValid(loginEcho.path("sameToken").asText())).isTrue();

        JsonNode loginConfigEcho = exchangeAndParseEcho(
                webTestClient.get().uri("/admin/auth/login-config").header(TENANT_HEADER, "9999"));
        assertThat(loginConfigEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(loginConfigEcho.path("path").asText()).isEqualTo("/admin/auth/login-config");
        assertThat(SaSameUtil.isValid(loginConfigEcho.path("sameToken").asText())).isTrue();
        assertThat(loginConfigEcho.path("tenantId").asText()).isEmpty();

        JsonNode captchaEcho = exchangeAndParseEcho(
                webTestClient.get().uri("/admin/auth/captcha").header(TENANT_HEADER, "9999"));
        assertThat(captchaEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(captchaEcho.path("path").asText()).isEqualTo("/admin/auth/captcha");
        assertThat(SaSameUtil.isValid(captchaEcho.path("sameToken").asText())).isTrue();
        assertThat(captchaEcho.path("tenantId").asText()).isEmpty();

        JsonNode downloadEcho = exchangeAndParseEcho(
                webTestClient.get().uri("/storage/local/download?key=demo.png"));
        assertThat(downloadEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(downloadEcho.path("path").asText()).isEqualTo("/storage/local/download");
        assertThat(SaSameUtil.isValid(downloadEcho.path("sameToken").asText())).isTrue();
    }

    @Test
    @DisplayName("应当仅允许平台租户 0 的 super_admin 切换 X-Tenant-Id，严禁 admin 角色或普通租户越权切换")
    void shouldAllowTenantSwitchOnlyForPlatformZeroSuperAdminAndRejectAdminRoleSpoof() throws IOException {
        // 1. 合法平台超管（tenant=0 + role=super_admin）允许切换至 1001
        String superAdminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        JsonNode superAdminEcho = exchangeAndParseEcho(webTestClient.get()
                .uri("/admin/system/user/page")
                .header(ADMIN_TOKEN_HEADER, superAdminToken)
                .header(TENANT_HEADER, "1001"));
        assertThat(SaSameUtil.isValid(superAdminEcho.path("sameToken").asText())).isTrue();
        assertThat(superAdminEcho.path("userId").asText()).isEqualTo("1");
        assertThat(superAdminEcho.path("tenantId").asText()).isEqualTo("1001");

        // 2. 平台租户下仅持 "admin" 角色不可冒充超管切换租户（保持自身 0）
        String plainAdminToken = mintAdminToken("0_2", "2", "0", List.of("admin"));
        JsonNode plainAdminEcho = exchangeAndParseEcho(webTestClient.get()
                .uri("/admin/system/user/page")
                .header(ADMIN_TOKEN_HEADER, plainAdminToken)
                .header(TENANT_HEADER, "1001"));
        assertThat(plainAdminEcho.path("userId").asText()).isEqualTo("2");
        assertThat(plainAdminEcho.path("tenantId").asText()).isEqualTo("0");

        // 3. 普通租户管理员不可跨租户切换（保持自身 2002）
        String tenantUserToken = mintAdminToken("2002_3", "3", "2002", List.of("dept_admin"));
        JsonNode tenantUserEcho = exchangeAndParseEcho(webTestClient.get()
                .uri("/admin/auth/info")
                .header(ADMIN_TOKEN_HEADER, tenantUserToken)
                .header(TENANT_HEADER, "1001"));
        assertThat(tenantUserEcho.path("userId").asText()).isEqualTo("3");
        assertThat(tenantUserEcho.path("tenantId").asText()).isEqualTo("2002");

        // 4. 非平台租户即使持有 super_admin 角色也因未命中 platform-tenant-ids=[0] 禁止切换
        String nonPlatformSuperToken = mintAdminToken("2002_4", "4", "2002", List.of("super_admin"));
        JsonNode nonPlatformEcho = exchangeAndParseEcho(webTestClient.get()
                .uri("/admin/system/user/page")
                .header(ADMIN_TOKEN_HEADER, nonPlatformSuperToken)
                .header(TENANT_HEADER, "1001"));
        assertThat(nonPlatformEcho.path("userId").asText()).isEqualTo("4");
        assertThat(nonPlatformEcho.path("tenantId").asText()).isEqualTo("2002");
    }

    @Test
    @DisplayName("应当单点托管 globalcors 跨域响应头、去重下游重复 CORS 头并拒绝非法来源")
    void shouldHostCorsCentrallyDedupeDownstreamHeadersAndRejectEvilOrigin() {
        webTestClient.options()
                .uri("/admin/auth/login")
                .header(HttpHeaders.ORIGIN, ALLOWED_DEV_ORIGIN)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED_DEV_ORIGIN)
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");

        EntityExchangeResult<byte[]> corsResult = webTestClient.get()
                .uri("/admin/auth/captcha?dupCors=true")
                .header(HttpHeaders.ORIGIN, ALLOWED_DEV_ORIGIN)
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();

        List<String> allowOrigins = corsResult.getResponseHeaders().get(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
        assertThat(allowOrigins).containsExactly(ALLOWED_DEV_ORIGIN);
        List<String> exposeHeaders = corsResult.getResponseHeaders().get(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS);
        assertThat(exposeHeaders).isNotNull();
        assertThat(String.join(",", exposeHeaders)).contains("X-Trace-Id");

        webTestClient.options()
                .uri("/admin/auth/login")
                .header(HttpHeaders.ORIGIN, EVIL_ORIGIN)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    @Test
    @DisplayName("C9: 当注入 ReactiveStringRedisTemplate 时，应当优先装配 ReactiveGatewaySaTokenRedisDao 且不回落内存实现")
    void shouldAutoConfigureReactiveRedisSaTokenDaoWhenReactiveRedisTemplatePresent() {
        SaTokenDao originalDao = SaManager.getSaTokenDao();
        try {
            new ReactiveWebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(
                            AtengGatewaySaTokenRedisAutoConfiguration.class,
                            SaBeanRegister.class,
                            SaBeanInject.class
                    ))
                    .withUserConfiguration(ReactiveRedisStubConfig.class)
                    .withPropertyValues(
                            "ateng.cloud.gateway.enabled=true",
                            "ateng.cloud.gateway.security.enabled=true",
                            "ateng.cloud.gateway.security.sa-token-enabled=true",
                            "ateng.cloud.gateway.security.sa-token-redis-dao-enabled=true",
                            "ateng.cloud.gateway.security.sa-token-redis-timeout=3s"
                    )
                    .run(context -> {
                        assertThat(context).hasSingleBean(SaTokenDao.class);
                        SaTokenDao wiredDao = context.getBean(SaTokenDao.class);
                        assertThat(wiredDao).isInstanceOf(ReactiveGatewaySaTokenRedisDao.class);
                        assertThat(wiredDao).isNotInstanceOf(SaTokenDaoDefaultImpl.class);
                        assertThat(SaManager.getSaTokenDao()).isSameAs(wiredDao);
                    });

            new ReactiveWebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(AtengGatewaySaTokenRedisAutoConfiguration.class))
                    .withUserConfiguration(ReactiveRedisStubConfig.class)
                    .withPropertyValues(
                            "ateng.cloud.gateway.enabled=true",
                            "ateng.cloud.gateway.security.enabled=true",
                            "ateng.cloud.gateway.security.sa-token-enabled=true",
                            "ateng.cloud.gateway.security.sa-token-redis-dao-enabled=false"
                    )
                    .run(context -> assertThat(context).doesNotHaveBean(ReactiveGatewaySaTokenRedisDao.class));
        } finally {
            SaManager.setSaTokenDao(originalDao);
        }
    }

    private String mintAdminToken(String loginId, String userId, String tenantId, List<String> roles) {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        assertThat(adminLogic.getTokenName()).isEqualTo(ADMIN_TOKEN_HEADER);
        String token = adminLogic.createLoginSession(loginId);
        mintedLoginIds.add(loginId);
        adminLogic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", roles
        ));
        return token;
    }

    private JsonNode exchangeAndParseEcho(WebTestClient.RequestHeadersSpec<?> requestSpec) throws IOException {
        EntityExchangeResult<byte[]> result = requestSpec.exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        byte[] body = result.getResponseBody();
        assertThat(body).isNotNull();
        return objectMapper.readTree(body);
    }

    private static HttpServer startStubServer(String serviceId) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> handleStubRequest(exchange, serviceId));
        server.start();
        return server;
    }

    private static void handleStubRequest(HttpExchange exchange, String serviceId) throws IOException {
        DOWNSTREAM_HITS.incrementAndGet();
        Headers reqHeaders = exchange.getRequestHeaders();
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("service", serviceId);
        payload.put("path", exchange.getRequestURI().getPath());
        payload.put("sameToken", safeHeader(reqHeaders, SAME_TOKEN_HEADER));
        payload.put("tenantId", safeHeader(reqHeaders, TENANT_HEADER));
        payload.put("userId", safeHeader(reqHeaders, USER_HEADER));

        Headers respHeaders = exchange.getResponseHeaders();
        respHeaders.set("Content-Type", "application/json;charset=UTF-8");
        String query = exchange.getRequestURI().getRawQuery();
        if (query != null && query.contains("dupCors=true")) {
            respHeaders.add(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://downstream-dup.example.com");
            respHeaders.add(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "false");
        }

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

    @EnableConfigurationProperties(AtengGatewayProperties.class)
    static class ReactiveRedisStubConfig {

        @Bean
        ReactiveStringRedisTemplate reactiveStringRedisTemplate() {
            return mock(ReactiveStringRedisTemplate.class);
        }
    }
}
