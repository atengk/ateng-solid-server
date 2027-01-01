package io.github.atengk.solid.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-portal} Cloud 网关三源路由（{@code solid-ext-portal-public-write}、
 * {@code solid-ext-portal-public-read}、{@code solid-ext-portal-admin}）、公开通道三排除配置、
 * 零匿名租户头防线、三壳操作日志敏参脱敏、{@code EXT:PORTAL_CFG} 与 {@code EXT:PORTAL_COMPOSE}
 * 脱壳前置围栏契约测试。
 *
 * @author Ateng
 * @since 2026-12-31
 */
class CloudGatewayExtPortalContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();
    private static final String PUBLIC_READ_PATH = "/portal/**";
    private static final String PUBLIC_WRITE_PREDICATE = "Path=/portal/leads/**,/portal/captcha";
    private static final String ADMIN_PATH = "/admin/ext/portal/**";
    private static final Pattern PORTAL_CFG_FENCE = Pattern.compile(
            "(?s)^[ \\t]*# === EXT:PORTAL_CFG:START ===\\R.*?^[ \\t]*# === EXT:PORTAL_CFG:END ===\\R?",
            Pattern.MULTILINE
    );

    @Test
    @DisplayName("Cloud 网关三源模板应当 1:1 严格对齐 3 条门户路由、三处公开排除与零匿名租户头防线")
    void shouldAlignExtPortalGatewayRoutesAndNacosTemplates() throws IOException {
        Path serverRoot = locateServerRoot();
        Path gatewayBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml");
        Path nacosGwPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");

        PropertySource<?> gatewayBase = loadYaml(gatewayBasePath, "gateway-base");
        PropertySource<?> nacosGw = loadYaml(nacosGwPath, "nacos-gateway");

        // 1. 静态保底 YAML 与 Nacos 网关模板必须严格对称声明三条路由及三处公开排除，严禁写入 exclude-paths 或 allow-header-paths
        for (PropertySource<?> gwYaml : List.of(gatewayBase, nacosGw)) {
            int writeIdx = findRouteIndexById(gwYaml, "solid-ext-portal-public-write");
            assertThat(writeIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + writeIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + writeIdx + "].order"))
                    .isEqualTo(-10);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + writeIdx + "].predicates[0]"))
                    .isEqualTo(PUBLIC_WRITE_PREDICATE);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + writeIdx + "].filters[0].name"))
                    .isEqualTo("RequestRateLimiter");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + writeIdx + "].filters[0].args.key-resolver"))
                    .isEqualTo("#{@ipKeyResolver}");
            assertThat(gwYaml.getProperty(
                    "spring.cloud.gateway.routes[" + writeIdx + "].filters[0].args.redis-rate-limiter.replenishRate"
            )).isEqualTo("${SOLID_EXT_PORTAL_LEAD_GW_REPLENISH:5}");
            assertThat(gwYaml.getProperty(
                    "spring.cloud.gateway.routes[" + writeIdx + "].filters[0].args.redis-rate-limiter.burstCapacity"
            )).isEqualTo("${SOLID_EXT_PORTAL_LEAD_GW_BURST:15}");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + writeIdx + "].metadata.response-timeout"))
                    .isEqualTo(15000);

            int readIdx = findRouteIndexById(gwYaml, "solid-ext-portal-public-read");
            assertThat(readIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + readIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + readIdx + "].order"))
                    .isEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + readIdx + "].predicates[0]"))
                    .isEqualTo("Path=" + PUBLIC_READ_PATH);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + readIdx + "].filters[0].name"))
                    .isEqualTo("RequestRateLimiter");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + readIdx + "].filters[0].args.key-resolver"))
                    .isEqualTo("#{@ipKeyResolver}");
            assertThat(gwYaml.getProperty(
                    "spring.cloud.gateway.routes[" + readIdx + "].filters[0].args.redis-rate-limiter.replenishRate"
            )).isEqualTo("${SOLID_EXT_PORTAL_PUBLIC_GW_REPLENISH:60}");
            assertThat(gwYaml.getProperty(
                    "spring.cloud.gateway.routes[" + readIdx + "].filters[0].args.redis-rate-limiter.burstCapacity"
            )).isEqualTo("${SOLID_EXT_PORTAL_PUBLIC_GW_BURST:120}");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + readIdx + "].metadata.response-timeout"))
                    .isEqualTo(15000);

            int adminIdx = findRouteIndexById(gwYaml, "solid-ext-portal-admin");
            assertThat(adminIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminIdx + "].order"))
                    .isEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminIdx + "].predicates[0]"))
                    .isEqualTo("Path=" + ADMIN_PATH);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminIdx + "].metadata.response-timeout"))
                    .isEqualTo(60000);

            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths"))
                    .contains(PUBLIC_READ_PATH)
                    .noneMatch(p -> p.contains("/admin/ext/portal"));
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.exclude-paths"))
                    .noneMatch(p -> p.contains("portal"));
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.tenant.allow-header-paths"))
                    .noneMatch(p -> p.contains("portal"));
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths"))
                    .contains(PUBLIC_READ_PATH);
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths"))
                    .contains(PUBLIC_READ_PATH);
        }

        // 2. 两份网关 YAML 均须完整包裹 4 组 EXT:PORTAL_CFG 裁剪围栏，剔除后仍可合法解析且零 portal 残留
        for (Path yamlPath : List.of(gatewayBasePath, nacosGwPath)) {
            String raw = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(countOccurrences(raw, "# === EXT:PORTAL_CFG:START ===")).isEqualTo(4);
            assertThat(countOccurrences(raw, "# === EXT:PORTAL_CFG:END ===")).isEqualTo(4);

            String stripped = PORTAL_CFG_FENCE.matcher(raw).replaceAll("");
            assertThat(stripped)
                    .doesNotContain(
                            "solid-ext-portal-public-write",
                            "solid-ext-portal-public-read",
                            "solid-ext-portal-admin",
                            "/portal/**"
                    );
            List<PropertySource<?>> parsed = YAML_LOADER.load(
                    "stripped-" + yamlPath.getFileName(),
                    new ByteArrayResource(stripped.getBytes(StandardCharsets.UTF_8))
            );
            assertThat(parsed).hasSize(1);
        }

        // 3. Nacos 动态路由 gateway-routes.json 与静态路由 1:1 严格同构
        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();

        RouteDefinition writeRoute = repository.getRoutesSnapshot().get("solid-ext-portal-public-write");
        assertThat(writeRoute).isNotNull();
        assertThat(writeRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(writeRoute.getOrder()).isEqualTo(-10);
        assertThat(writeRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/portal/leads/**")
                .containsEntry("_genkey_1", "/portal/captcha");
        assertThat(writeRoute.getFilters()).hasSize(1);
        assertThat(writeRoute.getFilters().getFirst().getName()).isEqualTo("RequestRateLimiter");
        assertThat(writeRoute.getFilters().getFirst().getArgs())
                .containsEntry("key-resolver", "#{@ipKeyResolver}")
                .containsEntry("redis-rate-limiter.replenishRate", "5")
                .containsEntry("redis-rate-limiter.burstCapacity", "15");
        assertThat(writeRoute.getMetadata()).containsEntry("response-timeout", 15000);

        RouteDefinition readRoute = repository.getRoutesSnapshot().get("solid-ext-portal-public-read");
        assertThat(readRoute).isNotNull();
        assertThat(readRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(readRoute.getOrder()).isZero();
        assertThat(readRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", PUBLIC_READ_PATH);
        assertThat(readRoute.getFilters()).hasSize(1);
        assertThat(readRoute.getFilters().getFirst().getName()).isEqualTo("RequestRateLimiter");
        assertThat(readRoute.getFilters().getFirst().getArgs())
                .containsEntry("key-resolver", "#{@ipKeyResolver}")
                .containsEntry("redis-rate-limiter.replenishRate", "60")
                .containsEntry("redis-rate-limiter.burstCapacity", "120");
        assertThat(readRoute.getMetadata()).containsEntry("response-timeout", 15000);

        RouteDefinition adminRoute = repository.getRoutesSnapshot().get("solid-ext-portal-admin");
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(adminRoute.getOrder()).isZero();
        assertThat(adminRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", ADMIN_PATH);
        assertThat(adminRoute.getMetadata()).containsEntry("response-timeout", 60000);
    }

    @Test
    @DisplayName("单体壳、Cloud 认证壳与 Cloud 系统壳操作日志脱敏清单及 Compose 编排围栏应当全部对齐")
    void shouldAlignOperateLogMaskParamsAndComposeFencesAcrossAllShells() throws IOException {
        Path serverRoot = locateServerRoot();
        List<Path> operateLogTargets = List.of(
                serverRoot.resolve("ateng-solid-bootstrap/src/main/resources/application.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-auth/src/main/resources/application.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application.yml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-auth.yaml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml")
        );

        for (Path yamlPath : operateLogTargets) {
            PropertySource<?> source = loadYaml(yamlPath, yamlPath.getFileName().toString());
            assertThat(readPropertyList(source, "ateng.boot.web.operate-log.default-exclude-params"))
                    .as("操作日志脱敏清单缺失门户敏参: %s", yamlPath)
                    .contains("captchaCode", "websiteTrap", "previewToken");

            String raw = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(raw)
                    .contains("# === EXT:PORTAL_CFG:START ===")
                    .contains("# === EXT:PORTAL_CFG:END ===");
        }

        // 核验服务端 Compose 模板已预埋 EXT:PORTAL_COMPOSE 围栏，且 Cloud auth 服务零门户侵入
        String monoCompose = Files.readString(serverRoot.resolve("deploy/compose/compose.yaml"), StandardCharsets.UTF_8);
        assertThat(countOccurrences(monoCompose, "# === EXT:PORTAL_COMPOSE:START ===")).isEqualTo(1);
        assertThat(countOccurrences(monoCompose, "# === EXT:PORTAL_COMPOSE:END ===")).isEqualTo(1);

        String cloudCompose = Files.readString(serverRoot.resolve("deploy/compose/compose.cloud.yaml"), StandardCharsets.UTF_8);
        assertThat(countOccurrences(cloudCompose, "# === EXT:PORTAL_COMPOSE:START ===")).isEqualTo(2);
        assertThat(countOccurrences(cloudCompose, "# === EXT:PORTAL_COMPOSE:END ===")).isEqualTo(2);
        int authStart = cloudCompose.indexOf("  auth:");
        int gatewayStart = cloudCompose.indexOf("  gateway:");
        assertThat(authStart).isGreaterThan(0);
        assertThat(gatewayStart).isGreaterThan(authStart);
        assertThat(cloudCompose.substring(authStart, gatewayStart)).doesNotContain("PORTAL");

        String envExample = Files.readString(serverRoot.resolve("deploy/compose/.env.example"), StandardCharsets.UTF_8);
        assertThat(envExample)
                .contains("# === EXT:PORTAL_COMPOSE:START ===")
                .contains("SOLID_EXT_PORTAL_ENABLED=false")
                .contains("SOLID_EXT_PORTAL_PUBLIC_GW_REPLENISH=60")
                .contains("SOLID_EXT_PORTAL_PUBLIC_GW_BURST=120")
                .contains("SOLID_EXT_PORTAL_LEAD_GW_REPLENISH=5")
                .contains("SOLID_EXT_PORTAL_LEAD_GW_BURST=15")
                .contains("# === EXT:PORTAL_COMPOSE:END ===");
    }

    private static int findRouteIndexById(PropertySource<?> gwYaml, String targetId) {
        for (int idx = 0; idx < 128; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if (targetId.equals(id.toString())) {
                return idx;
            }
        }
        return -1;
    }

    private static List<String> readPropertyList(PropertySource<?> source, String prefix) {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 128; i++) {
            Object val = source.getProperty(prefix + "[" + i + "]");
            if (val == null) {
                break;
            }
            values.add(val.toString());
        }
        return values;
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(token, idx)) >= 0) {
            count++;
            idx += token.length();
        }
        return count;
    }

    private static PropertySource<?> loadYaml(Path path, String name) throws IOException {
        List<PropertySource<?>> sources = YAML_LOADER.load(name, new FileSystemResource(path));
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
