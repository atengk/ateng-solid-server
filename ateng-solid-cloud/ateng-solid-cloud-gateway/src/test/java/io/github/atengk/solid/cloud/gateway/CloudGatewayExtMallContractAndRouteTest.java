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
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.filter.FilterDefinition;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-mall} Cloud 网关三路由三源对齐、{@code EXT:MALL_CFG} 围栏剥离无残留以及
 * {@code /app/mall/public/**} 兼顾匿名游客合法 {@code X-Tenant-Id} 与已登录会员锁定会话租户的集成测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtMallContractAndRouteTest {

    private static final Logger log = LoggerFactory.getLogger(CloudGatewayExtMallContractAndRouteTest.class);
    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();
    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static final String SYSTEM_SERVICE_ID = "ateng-solid-cloud-system";
    private static final String ADMIN_LOGIN_TYPE = "admin";
    private static final String APP_LOGIN_TYPE = "app";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String APP_TOKEN_HEADER = "satoken-app";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String LOGIN_USER_ATTR = "login_user";

    private static HttpServer systemStubServer;
    private static int systemStubPort;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<String> mintedAdminIds = new ArrayList<>();
    private final List<String> mintedAppIds = new ArrayList<>();

    @BeforeAll
    static void startStub() throws IOException {
        systemStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        systemStubServer.createContext("/", CloudGatewayExtMallContractAndRouteTest::handleStub);
        systemStubServer.start();
        systemStubPort = systemStubServer.getAddress().getPort();
    }

    @AfterAll
    static void stopStub() {
        if (systemStubServer != null) {
            systemStubServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void configureDiscovery(DynamicPropertyRegistry registry) {
        Supplier<Object> systemUri = () -> "http://127.0.0.1:" + systemStubPort;
        registry.add("spring.cloud.discovery.client.simple.instances." + SYSTEM_SERVICE_ID + "[0].uri", systemUri);
    }

    @AfterEach
    void cleanUpSessions() {
        StpLogic adminLogic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        for (String id : mintedAdminIds) {
            try {
                adminLogic.logout(id);
            } catch (RuntimeException ex) {
                log.warn("清理管理端测试会话失败: loginId={}", id, ex);
            }
        }
        mintedAdminIds.clear();
        StpLogic appLogic = SaTokenGatewayFilter.getOrCreateStpLogic(APP_LOGIN_TYPE);
        for (String id : mintedAppIds) {
            try {
                appLogic.logout(id);
            } catch (RuntimeException ex) {
                log.warn("清理 C 端测试会话失败: loginId={}", id, ex);
            }
        }
        mintedAppIds.clear();
    }

    @Test
    @DisplayName("静态 YAML、Nacos 模板与 gateway-routes.json 须三处 1:1 对齐 mall 三路由且 /app/mall/public/** 严禁进 anonymous-only-paths")
    void shouldAlignMallRoutesAcrossThreeSources() throws IOException {
        Path serverRoot = locateServerRoot();
        Path gwBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml");
        Path gwNacosPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");
        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");

        assertStaticYaml(loadYaml(gwBasePath, "gw-base"));
        assertStaticYaml(loadYaml(gwNacosPath, "gw-nacos"));

        for (Path yamlPath : List.of(gwBasePath, gwNacosPath)) {
            String raw = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(raw).contains("# === EXT:MALL_CFG:START ===", "# === EXT:MALL_CFG:END ===");
            String stripped = raw.replaceAll("(?s)\\s*# === EXT:MALL_CFG:START ===.*?# === EXT:MALL_CFG:END ===", "");
            assertThat(stripped)
                    .containsPattern("(?m)^      routes:\\s*$")
                    .containsPattern("(?m)^        exclude-paths:\\s*$");
        }

        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();
        assertRoute(snapshot.get("solid-ext-mall-public"), "lb://ateng-solid-cloud-system", -10, "/app/mall/public/**", 15000);
        assertRoute(snapshot.get("solid-ext-mall-app"), "lb://ateng-solid-cloud-system", 0, "/app/mall/**", 30000);
        assertRoute(snapshot.get("solid-ext-mall-admin"), "lb://ateng-solid-cloud-system", 0, "/admin/ext/mall/**", 30000);
    }

    @Test
    @DisplayName("网关分流：公开路径兼顾游客 X-Tenant-Id 与会员租户锁死；受保护 /app/mall/** 强校 satoken-app；后台强校 satoken-admin")
    void shouldEnforceMallRouteSecurityAndTenantIsolation() throws IOException {
        // 1. 匿名游客带合法 X-Tenant-Id 访问 /app/mall/public/home -> 放行透传
        EntityExchangeResult<byte[]> anonRes = webTestClient.get()
                .uri("/app/mall/public/home")
                .header(TENANT_HEADER, "2002")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode anonEcho = objectMapper.readTree(anonRes.getResponseBody());
        assertThat(anonEcho.path("service").asText()).isEqualTo(SYSTEM_SERVICE_ID);
        assertThat(anonEcho.path("tenantId").asText()).isEqualTo("2002");
        assertThat(SaSameUtil.isValid(anonEcho.path("sameToken").asText())).isTrue();

        // 2. 已登录会员访问 /app/mall/public/home 伪造 X-Tenant-Id -> 锁死为会话租户 2001
        String appToken = mintAppToken("2001_80001", "80001", "2001");
        EntityExchangeResult<byte[]> memberPublicRes = webTestClient.get()
                .uri("/app/mall/public/home")
                .header(APP_TOKEN_HEADER, appToken)
                .header(TENANT_HEADER, "9999")
                .exchange()
                .expectStatus().isOk()
                .expectBody().returnResult();
        JsonNode memberPublicEcho = objectMapper.readTree(memberPublicRes.getResponseBody());
        assertThat(memberPublicEcho.path("tenantId").asText()).isEqualTo("2001");

        // 3. /app/mall/cart 未登录与 satoken-admin 均 401
        webTestClient.get().uri("/app/mall/cart").exchange().expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        String adminToken = mintAdminToken("0_1", "1", "0", List.of("super_admin"));
        webTestClient.get().uri("/app/mall/cart")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);

        // 4. /admin/ext/mall/products/page 强校 satoken-admin
        webTestClient.get().uri("/admin/ext/mall/products/page")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
        webTestClient.get().uri("/admin/ext/mall/products/page")
                .header(ADMIN_TOKEN_HEADER, adminToken)
                .exchange()
                .expectStatus().isOk();
    }

    private String mintAppToken(String loginId, String userId, String tenantId) {
        StpLogic logic = SaTokenGatewayFilter.getOrCreateStpLogic(APP_LOGIN_TYPE);
        String token = logic.createLoginSession(loginId, new SaLoginParameter().setTimeout(604800L).setActiveTimeout(-1L));
        mintedAppIds.add(loginId);
        logic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", List.of()
        ));
        return token;
    }

    private String mintAdminToken(String loginId, String userId, String tenantId, List<String> roles) {
        StpLogic logic = SaTokenGatewayFilter.getOrCreateStpLogic(ADMIN_LOGIN_TYPE);
        String token = logic.createLoginSession(loginId);
        mintedAdminIds.add(loginId);
        logic.getSessionByLoginId(loginId).set(LOGIN_USER_ATTR, Map.of(
                "userId", Long.valueOf(userId),
                "tenantId", Long.valueOf(tenantId),
                "roles", roles
        ));
        return token;
    }

    private static void assertStaticYaml(PropertySource<?> ps) {
        List<String> excludes = readList(ps, "ateng.cloud.gateway.security.exclude-paths");
        List<String> anonOnly = readList(ps, "ateng.cloud.gateway.security.anonymous-only-paths");
        assertThat(excludes).contains("/app/mall/public/**");
        assertThat(anonOnly).doesNotContain("/app/mall/public/**");
    }

    private static void assertRoute(
            RouteDefinition route,
            String uri,
            int order,
            String path,
            int timeout
    ) {
        assertThat(route).isNotNull();
        assertThat(route.getUri()).isEqualTo(URI.create(uri));
        assertThat(route.getOrder()).isEqualTo(order);
        assertThat(route.getPredicates().getFirst().getArgs()).containsEntry("_genkey_0", path);
        assertThat(route.getFilters()).extracting(FilterDefinition::getName).doesNotContain("StripPrefix");
        assertThat(route.getMetadata()).containsEntry("response-timeout", timeout);
    }

    private static List<String> readList(PropertySource<?> ps, String prefix) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            Object v = ps.getProperty(prefix + "[" + i + "]");
            if (v == null) {
                break;
            }
            list.add(v.toString());
        }
        return list;
    }

    private static PropertySource<?> loadYaml(Path path, String name) throws IOException {
        List<PropertySource<?>> sources = YAML_LOADER.load(name, new FileSystemResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static void handleStub(HttpExchange exchange) throws IOException {
        Headers reqHeaders = exchange.getRequestHeaders();
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("code", "200");
        payload.put("service", SYSTEM_SERVICE_ID);
        payload.put("path", exchange.getRequestURI().getPath());
        payload.put("sameToken", safeHeader(reqHeaders, SAME_TOKEN_HEADER));
        payload.put("tenantId", safeHeader(reqHeaders, TENANT_HEADER));
        byte[] bytes = STUB_MAPPER.writeValueAsBytes(payload);
        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String safeHeader(Headers headers, String name) {
        String v = headers.getFirst(name);
        return v == null ? "" : v;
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
