package io.github.atengk.solid.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-desktop} Cloud 网关静态保底路由（{@code solid-ext-desktop-public} 与 {@code solid-ext-desktop}）、
 * Nacos 动态路由、公开通道三排除配置、{@code EXT:DESKTOP_CFG} 围栏及系统模板敏参脱敏专属契约测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class CloudGatewayExtDesktopContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();
    private static final String PUBLIC_PATH = "/public/ext/desktop/**";
    private static final String ADMIN_PATH = "/admin/ext/desktop/**";

    @Test
    @DisplayName("Cloud 网关三源模板应当完整声明 solid-ext-desktop-public 与 solid-ext-desktop 路由及公开通道三排除")
    void shouldAlignExtDesktopGatewayRoutesAndNacosTemplates() throws IOException {
        Path serverRoot = locateServerRoot();
        Path gatewayBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml");
        Path nacosGwPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");

        PropertySource<?> gatewayBase = loadYaml(gatewayBasePath, "gateway-base");
        PropertySource<?> nacosGw = loadYaml(nacosGwPath, "nacos-gateway");

        // 1. 静态保底 YAML 与 Nacos 网关模板必须严格对称声明双路由与三处公开排除，禁止误入 exclude-paths
        for (PropertySource<?> gwYaml : List.of(gatewayBase, nacosGw)) {
            int publicRouteIdx = findRouteIndexById(gwYaml, "solid-ext-desktop-public");
            assertThat(publicRouteIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].order"))
                    .isEqualTo(-10);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].predicates[0]"))
                    .isEqualTo("Path=" + PUBLIC_PATH);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].filters[0].name"))
                    .isEqualTo("RequestRateLimiter");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].filters[0].args.key-resolver"))
                    .isEqualTo("#{@ipKeyResolver}");
            assertThat(gwYaml.getProperty(
                    "spring.cloud.gateway.routes[" + publicRouteIdx + "].filters[0].args.redis-rate-limiter.replenishRate"
            )).isEqualTo("${SOLID_EXT_DESKTOP_PUBLIC_GW_REPLENISH:30}");
            assertThat(gwYaml.getProperty(
                    "spring.cloud.gateway.routes[" + publicRouteIdx + "].filters[0].args.redis-rate-limiter.burstCapacity"
            )).isEqualTo("${SOLID_EXT_DESKTOP_PUBLIC_GW_BURST:60}");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].metadata.response-timeout"))
                    .isEqualTo(15000);

            int adminRouteIdx = findRouteIndexById(gwYaml, "solid-ext-desktop");
            assertThat(adminRouteIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminRouteIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminRouteIdx + "].order"))
                    .isEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminRouteIdx + "].predicates[0]"))
                    .isEqualTo("Path=" + ADMIN_PATH);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminRouteIdx + "].metadata.response-timeout"))
                    .isEqualTo(30000);

            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths"))
                    .contains(PUBLIC_PATH)
                    .noneMatch(p -> p.contains("/admin/ext/desktop"));
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.exclude-paths"))
                    .noneMatch(p -> p.contains("desktop"));
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths"))
                    .contains(PUBLIC_PATH);
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths"))
                    .contains(PUBLIC_PATH);
        }

        // 2. 两份网关 YAML 均须完整包裹 EXT:DESKTOP_CFG 裁剪围栏
        for (Path yamlPath : List.of(gatewayBasePath, nacosGwPath)) {
            String raw = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(raw)
                    .contains("# === EXT:DESKTOP_CFG:START ===")
                    .contains("# === EXT:DESKTOP_CFG:END ===");
        }

        // 3. Nacos 动态路由 gateway-routes.json 与静态路由严格同构
        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();

        RouteDefinition desktopPublicRoute = repository.getRoutesSnapshot().get("solid-ext-desktop-public");
        assertThat(desktopPublicRoute).isNotNull();
        assertThat(desktopPublicRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(desktopPublicRoute.getOrder()).isEqualTo(-10);
        assertThat(desktopPublicRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", PUBLIC_PATH);
        assertThat(desktopPublicRoute.getFilters()).hasSize(1);
        assertThat(desktopPublicRoute.getFilters().getFirst().getName()).isEqualTo("RequestRateLimiter");
        assertThat(desktopPublicRoute.getFilters().getFirst().getArgs())
                .containsEntry("key-resolver", "#{@ipKeyResolver}")
                .containsEntry("redis-rate-limiter.replenishRate", "30")
                .containsEntry("redis-rate-limiter.burstCapacity", "60");
        assertThat(desktopPublicRoute.getMetadata()).containsEntry("response-timeout", 15000);

        RouteDefinition desktopAdminRoute = repository.getRoutesSnapshot().get("solid-ext-desktop");
        assertThat(desktopAdminRoute).isNotNull();
        assertThat(desktopAdminRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(desktopAdminRoute.getOrder()).isZero();
        assertThat(desktopAdminRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", ADMIN_PATH);
        assertThat(desktopAdminRoute.getMetadata()).containsEntry("response-timeout", 30000);

        // 4. Nacos 系统中心配置模板同步声明 ext.desktop 占位符与设备密钥/签名敏参脱敏清单
        PropertySource<?> nacosSystem = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml"),
                "nacos-system"
        );
        assertThat(nacosSystem.getProperty("ateng.solid.ext.desktop.enabled"))
                .isEqualTo("${SOLID_EXT_DESKTOP_ENABLED:false}");
        assertThat(nacosSystem.getProperty("ateng.solid.ext.desktop.allow-http-download-url"))
                .isEqualTo("${SOLID_EXT_DESKTOP_ALLOW_HTTP_DOWNLOAD_URL:false}");
        assertThat(readPropertyList(nacosSystem, "ateng.boot.web.operate-log.default-exclude-params"))
                .contains("deviceSecret", "signature");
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
