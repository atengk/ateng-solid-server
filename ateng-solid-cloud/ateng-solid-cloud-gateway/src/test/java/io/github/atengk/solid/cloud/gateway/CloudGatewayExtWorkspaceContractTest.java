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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-workspace} Cloud 网关路由（{@code solid-ext-workspace}）三源同构配置、
 * 强制登录零匿名白名单、{@code EXT:WORKSPACE_CFG} 围栏及系统模板契约测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class CloudGatewayExtWorkspaceContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();
    private static final String WORKSPACE_PATH = "/admin/ext/workspace/**";

    @Test
    @DisplayName("网关静态 YAML、Nacos 网关模板与 gateway-routes.json 均须对齐 solid-ext-workspace 路由与零匿名白名单")
    void shouldAlignExtWorkspaceRouteAcrossAllThreeSources() throws IOException {
        Path serverRoot = locateServerRoot();
        Path gatewayBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml");
        Path nacosGatewayPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");

        // 1. 静态保底 YAML 与 Nacos 网关模板严格对齐单条认证路由且零任何匿名/跳过加密/跳过验签例外
        PropertySource<?> gatewayBase = loadYaml(gatewayBasePath, "gateway-base");
        assertStaticRoutes(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(nacosGatewayPath, "nacos-gateway");
        assertStaticRoutes(nacosGateway);

        for (Path yamlPath : List.of(gatewayBasePath, nacosGatewayPath)) {
            String raw = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(raw)
                    .contains("# === EXT:WORKSPACE_CFG:START ===")
                    .contains("# === EXT:WORKSPACE_CFG:END ===");
        }

        // 2. Nacos 动态路由 JSON 严格同构
        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition workspaceRoute = snapshot.get("solid-ext-workspace");
        assertThat(workspaceRoute).isNotNull();
        assertThat(workspaceRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(workspaceRoute.getOrder()).isZero();
        assertThat(workspaceRoute.getPredicates()).hasSize(1);
        assertThat(workspaceRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", WORKSPACE_PATH);
        assertThat(workspaceRoute.getMetadata()).containsEntry("response-timeout", 30000);

        // 3. Nacos 系统中心模板完整声明 ext.workspace 配置段与默认限额基线
        PropertySource<?> nacosSystem = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml"),
                "nacos-system"
        );
        assertThat(nacosSystem.getProperty("ateng.solid.ext.workspace.enabled"))
                .isEqualTo("${SOLID_EXT_WORKSPACE_ENABLED:false}");
        assertThat(nacosSystem.getProperty("ateng.solid.ext.workspace.max-notes-per-user"))
                .isEqualTo(500);
        assertThat(nacosSystem.getProperty("ateng.solid.ext.workspace.max-todos-per-user"))
                .isEqualTo(1000);
        assertThat(nacosSystem.getProperty("ateng.solid.ext.workspace.max-snippets-per-user"))
                .isEqualTo(500);
        assertThat(nacosSystem.getProperty("ateng.solid.ext.workspace.search-provider-timeout"))
                .isEqualTo("1500ms");
    }

    private static void assertStaticRoutes(PropertySource<?> gwYaml) {
        int routeIdx = findRouteIndexById(gwYaml, "solid-ext-workspace");
        assertThat(routeIdx).isGreaterThanOrEqualTo(0);
        assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + routeIdx + "].uri"))
                .isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + routeIdx + "].order"))
                .isEqualTo(0);
        assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + routeIdx + "].predicates[0]"))
                .isEqualTo("Path=" + WORKSPACE_PATH);
        assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + routeIdx + "].metadata.response-timeout"))
                .isEqualTo(30000);

        assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.exclude-paths"))
                .noneMatch(p -> p.contains("workspace"));
        assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .noneMatch(p -> p.contains("workspace"));
        assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths"))
                .noneMatch(p -> p.contains("workspace"));
        assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths"))
                .noneMatch(p -> p.contains("workspace"));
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
        for (int i = 0; i < 64; i++) {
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
