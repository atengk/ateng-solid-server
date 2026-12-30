package io.github.atengk.solid.cloud.gateway;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.cloud.gateway.filter.SaTokenGatewayFilter;
import io.github.atengk.cloud.gateway.model.GatewayCorsPolicy;
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import io.github.atengk.solid.cloud.gateway.config.SsoServerGatewayCorsOriginProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.redis.core.ReactiveSetOperations;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@code ext-sso-server} Cloud 网关 4 条精确路由、{@code anonymous-only-paths} 清洗隔离、
 * {@code crypto}/{@code sign} 排除与 {@code C21} 动态路径级 CORS 策略测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtSsoServerContractAndRouteTest {

    private static final String AUTH_SERVICE_ID = "ateng-solid-cloud-auth";
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String TENANT_ID_HEADER = "X-Tenant-Id";
    private static final String LOGIN_USER_ATTR = "login_user";
    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();

    private final List<String> mintedLoginIds = new java.util.ArrayList<>();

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

    @BeforeAll
    static void startDownstreamStubs() throws IOException {
        authStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        authStubServer.createContext("/", ex -> handleStubRequest(ex, AUTH_SERVICE_ID));
        authStubServer.start();
        authStubPort = authStubServer.getAddress().getPort();

        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", ex -> handleStubRequest(ex, SYSTEM_SERVICE_ID));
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

    @AfterEach
    void cleanUpSessions() {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        for (String loginId : mintedLoginIds) {
            try {
                adminLogic.logout(loginId);
            } catch (RuntimeException ignored) {
                // ignore cleanup failure
            }
        }
        mintedLoginIds.clear();
    }

    @DynamicPropertySource
    static void configureDiscoveryInstances(DynamicPropertyRegistry registry) {
        Supplier<Object> authUri = () -> "http://127.0.0.1:" + authStubPort;
        Supplier<Object> systemUri = () -> "http://127.0.0.1:" + systemStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + AUTH_SERVICE_ID + "[0].uri", authUri);
        registry.add("spring.cloud.discovery.client.simple.instances." + SYSTEM_SERVICE_ID + "[0].uri", systemUri);
    }

    @Test
    @DisplayName("静态配置、Nacos 网关模板与动态路由清单对齐 4 条路由、anonymous-only-paths 与 crypto/sign 排除")
    void shouldAlignFourRoutesAnonymousOnlyAndCryptoSignExclusions() throws IOException {
        Path serverRoot = locateServerRoot();
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

        Path gwBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml");
        Path gwNacosPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");
        PropertySource<?> gwBase = loadYaml(loader, "gw-base", gwBasePath);
        PropertySource<?> gwNacos = loadYaml(loader, "gw-nacos", gwNacosPath);

        for (PropertySource<?> ps : List.of(gwBase, gwNacos)) {
            assertThat(ps.getProperty("ateng.cloud.gateway.crypto.exclude-paths[0]")).isEqualTo("/.well-known/*");
            assertThat(ps.getProperty("ateng.cloud.gateway.crypto.exclude-paths[1]")).isEqualTo("/oauth2/*");
            assertThat(ps.getProperty("ateng.cloud.gateway.sign.exclude-paths[0]")).isEqualTo("/.well-known/*");
            assertThat(ps.getProperty("ateng.cloud.gateway.sign.exclude-paths[1]")).isEqualTo("/oauth2/*");
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.allowed-custom-schemes"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ALLOWED_CUSTOM_SCHEMES:}");
        }

        // 校验 crypto/sign 及 exclude-paths 父键已抽离 EXT:SSO_SERVER_CFG 围栏，避免单裁 sso-server 时误删其他扩展排除路径
        for (Path yamlPath : List.of(gwBasePath, gwNacosPath)) {
            String rawYaml = Files.readString(yamlPath, StandardCharsets.UTF_8);
            String withoutSsoFence = rawYaml.replaceAll(
                    "(?s)# === EXT:SSO_SERVER_CFG:START ===.*?# === EXT:SSO_SERVER_CFG:END ===", "");
            assertThat(withoutSsoFence)
                    .as("剔除 EXT:SSO_SERVER_CFG 围栏后 %s 必须保留 crypto/sign 父键与 exclude-paths", yamlPath.getFileName())
                    .containsPattern("(?m)^      crypto:\\s*$")
                    .containsPattern("(?m)^      sign:\\s*$")
                    .containsPattern("(?m)^        exclude-paths:\\s*$");
        }

        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null);
        String json = Files.readString(serverRoot.resolve("deploy/nacos/gateway-routes.json"), StandardCharsets.UTF_8);
        assertThat(repository.publishRoutes(json, false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        assertThat(snapshot.get("solid-ext-sso-server-wellknown").getUri()).isEqualTo(URI.create("lb://" + AUTH_SERVICE_ID));
        assertThat(snapshot.get("solid-ext-sso-server-protocol").getUri()).isEqualTo(URI.create("lb://" + AUTH_SERVICE_ID));
        assertThat(snapshot.get("solid-ext-sso-server-auth-admin").getOrder()).isEqualTo(-10);
        assertThat(snapshot.get("solid-ext-sso-server-auth-admin").getUri()).isEqualTo(URI.create("lb://" + AUTH_SERVICE_ID));
        assertThat(snapshot.get("solid-ext-sso-server-manage").getOrder()).isZero();
        assertThat(snapshot.get("solid-ext-sso-server-manage").getUri()).isEqualTo(URI.create("lb://" + SYSTEM_SERVICE_ID));
    }

    @Test
    @DisplayName("公开协议路由通过 anonymous-only-paths 清洗身份头且受保护桥接/管理路由未登录拦截 401")
    void shouldStripTokenHeaderOnAnonymousProtocolPathsAndProtectAdminRoutes() throws IOException {
        List<RouteDefinition> routes = routeDefinitionLocator.getRouteDefinitions().collectList().block();
        assertThat(routes).isNotNull();
        assertThat(routes).extracting(RouteDefinition::getId).contains(
                "solid-ext-sso-server-wellknown",
                "solid-ext-sso-server-protocol",
                "solid-ext-sso-server-auth-admin",
                "solid-ext-sso-server-manage"
        );

        String adminToken = mintAdminToken("9950_9960", "9960", "9950");

        // 匿名访问 Discovery 即使顺带有效 satoken-admin 与伪造身份头，经 anonymous-only-paths 必须彻底清洗 X-User-Id/X-Tenant-Id
        EntityExchangeResult<byte[]> discoveryRes = webTestClient.get()
                .uri("/.well-known/openid-configuration")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .header(USER_ID_HEADER, "999999")
                .header(TENANT_ID_HEADER, "888888")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode discoveryEcho = objectMapper.readTree(discoveryRes.getResponseBody());
        assertThat(discoveryEcho.path("service").asText()).isEqualTo(AUTH_SERVICE_ID);
        assertThat(discoveryEcho.path("userId").asText()).isEmpty();
        assertThat(discoveryEcho.path("tenantId").asText()).isEmpty();
        assertThat(SaSameUtil.isValid(discoveryEcho.path("sameToken").asText())).isTrue();

        // /admin/ext/sso-server/authorize/inspect 与 /admin/ext/sso-server/clients/page 未登录必须返回 401
        webTestClient.post()
                .uri("/admin/ext/sso-server/authorize/inspect")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get()
                .uri("/admin/ext/sso-server/clients/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("SsoServerGatewayCorsOriginProvider 正确区分公开只读、Redis Set 动态放行/拒绝与他路透传")
    void shouldResolveGatewayCorsPoliciesProperly() {
        ReactiveStringRedisTemplate redisTemplate = mock(ReactiveStringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ReactiveSetOperations<String, String> setOps = mock(ReactiveSetOperations.class);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members(anyString())).thenReturn(Flux.just(
                "https://app.example.com/",
                "tauri://localhost",
                "javascript://localhost"
        ));

        @SuppressWarnings("unchecked")
        ObjectProvider<ReactiveStringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redisTemplate);

        SsoServerGatewayCorsOriginProvider corsProvider =
                new SsoServerGatewayCorsOriginProvider(provider, new MockEnvironment());

        // Discovery 公开只读
        GatewayCorsPolicy discoveryPolicy = corsProvider.resolve(
                MockServerWebExchange.from(MockServerHttpRequest.get("/.well-known/jwks.json"))).block();
        assertThat(discoveryPolicy).isNotNull();
        assertThat(discoveryPolicy.isAllowAnyOrigin()).isTrue();
        assertThat(discoveryPolicy.isAllowCredentials()).isFalse();

        // 默认空 allowed-custom-schemes 下，Token 端点仅放行合法 HTTPS 来源并 Fail-Closed 拦截自定义与危险 Origin
        GatewayCorsPolicy tokenPolicy = corsProvider.resolve(
                MockServerWebExchange.from(MockServerHttpRequest.post("/oauth2/token"))).block();
        assertThat(tokenPolicy).isNotNull();
        assertThat(tokenPolicy.isOriginAllowed("https://app.example.com")).isTrue();
        assertThat(tokenPolicy.isOriginAllowed("https://evil.example.com")).isFalse();
        assertThat(tokenPolicy.isOriginAllowed("tauri://localhost")).isFalse();
        assertThat(tokenPolicy.isOriginAllowed("javascript://localhost")).isFalse();
        assertThat(tokenPolicy.isAllowCredentials()).isFalse();

        // 显式透传受控 allowed-custom-schemes 后，C27 对称放行白名单桌面壳 Origin 并持续阻断未命中与高危 Origin
        MockEnvironment customSchemeEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.sso-server.allowed-custom-schemes", "solid-desktop, tauri, javascript");
        SsoServerGatewayCorsOriginProvider customSchemeCorsProvider =
                new SsoServerGatewayCorsOriginProvider(provider, customSchemeEnv);
        GatewayCorsPolicy customTokenPolicy = customSchemeCorsProvider.resolve(
                MockServerWebExchange.from(MockServerHttpRequest.post("/oauth2/token"))).block();
        assertThat(customTokenPolicy).isNotNull();
        assertThat(customTokenPolicy.getAllowedCustomSchemes()).containsExactlyInAnyOrder("solid-desktop", "tauri");
        assertThat(customTokenPolicy.isOriginAllowed("https://app.example.com")).isTrue();
        assertThat(customTokenPolicy.isOriginAllowed("tauri://localhost")).isTrue();
        assertThat(customTokenPolicy.isOriginAllowed("other-app://localhost")).isFalse();
        assertThat(customTokenPolicy.isOriginAllowed("javascript://localhost")).isFalse();
        assertThat(customTokenPolicy.isAllowCredentials()).isFalse();

        // Redis 仅存在未放行自定义 Origin 时返回 Fail-Closed 拒绝策略
        ReactiveStringRedisTemplate onlyCustomRedis = mock(ReactiveStringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ReactiveSetOperations<String, String> onlyCustomSetOps = mock(ReactiveSetOperations.class);
        when(onlyCustomRedis.opsForSet()).thenReturn(onlyCustomSetOps);
        when(onlyCustomSetOps.members(anyString())).thenReturn(Flux.just("tauri://localhost"));
        @SuppressWarnings("unchecked")
        ObjectProvider<ReactiveStringRedisTemplate> onlyCustomProvider = mock(ObjectProvider.class);
        when(onlyCustomProvider.getIfAvailable()).thenReturn(onlyCustomRedis);
        GatewayCorsPolicy closedOnlyCustomPolicy = new SsoServerGatewayCorsOriginProvider(
                onlyCustomProvider, new MockEnvironment())
                .resolve(MockServerWebExchange.from(MockServerHttpRequest.post("/oauth2/userinfo"))).block();
        assertThat(closedOnlyCustomPolicy).isNotNull();
        assertThat(closedOnlyCustomPolicy.isDenied()).isTrue();

        // 无 Redis 环境下 Fail-Closed 拒绝
        @SuppressWarnings("unchecked")
        ObjectProvider<ReactiveStringRedisTemplate> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);
        SsoServerGatewayCorsOriginProvider failClosedProvider =
                new SsoServerGatewayCorsOriginProvider(emptyProvider, new MockEnvironment());
        GatewayCorsPolicy deniedPolicy = failClosedProvider.resolve(
                MockServerWebExchange.from(MockServerHttpRequest.post("/oauth2/token"))).block();
        assertThat(deniedPolicy).isNotNull();
        assertThat(deniedPolicy.isDenied()).isTrue();

        // /admin/** 一律返回 Mono.empty() 透传
        assertThat(corsProvider.resolve(
                MockServerWebExchange.from(MockServerHttpRequest.get("/admin/system/user/page"))).block()).isNull();
    }

    private String mintAdminToken(String loginId, String userId, String tenantId) {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        String token = adminLogic.createLoginSession(loginId);
        mintedLoginIds.add(loginId);
        adminLogic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", List.of("admin")
        ));
        return token;
    }

    private static void handleStubRequest(HttpExchange exchange, String serviceId) throws IOException {
        Headers reqHeaders = exchange.getRequestHeaders();
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("service", serviceId);
        payload.put("path", exchange.getRequestURI().getPath());
        String adminToken = reqHeaders.getFirst(ADMIN_TOKEN_HEADER);
        payload.put("adminToken", adminToken == null ? "" : adminToken);
        String userId = reqHeaders.getFirst(USER_ID_HEADER);
        payload.put("userId", userId == null ? "" : userId);
        String tenantId = reqHeaders.getFirst(TENANT_ID_HEADER);
        payload.put("tenantId", tenantId == null ? "" : tenantId);
        String sameToken = reqHeaders.getFirst(SAME_TOKEN_HEADER);
        payload.put("sameToken", sameToken == null ? "" : sameToken);

        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        byte[] bytes = STUB_MAPPER.writeValueAsBytes(payload);
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static PropertySource<?> loadYaml(YamlPropertySourceLoader loader, String name, Path path) throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new FileSystemResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static Path locateServerRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && current != null; i++) {
            if (Files.isRegularFile(current.resolve("pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-cloud/pom.xml"))) {
                return current;
            }
            if (Files.isRegularFile(current.resolve("ateng-solid-server/pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-server/ateng-solid-cloud/pom.xml"))) {
                return current.resolve("ateng-solid-server");
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法定位 ateng-solid-server 仓库根目录");
    }
}
