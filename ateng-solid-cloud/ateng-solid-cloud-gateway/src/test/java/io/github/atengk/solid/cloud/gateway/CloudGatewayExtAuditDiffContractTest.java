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
 * {@code ext-audit-diff} Cloud 网关路由（{@code solid-ext-audit-diff}）三处同源配置契约测试（强制登录、零匿名白名单）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class CloudGatewayExtAuditDiffContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静态 YAML、Nacos 网关模板与 gateway-routes.json 均须对齐 solid-ext-audit-diff 路由与零匿名白名单")
    void shouldAlignAuditDiffRouteAcrossAllThreeSources() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertStaticRoutes(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );
        assertStaticRoutes(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition auditDiffRoute = snapshot.get("solid-ext-audit-diff");
        assertThat(auditDiffRoute).isNotNull();
        assertThat(auditDiffRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(auditDiffRoute.getOrder()).isZero();
        assertThat(auditDiffRoute.getPredicates()).hasSize(1);
        assertThat(auditDiffRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/audit-diff/**");
    }

    private static void assertStaticRoutes(PropertySource<?> gwYaml) {
        boolean foundAuditDiff = false;
        for (int idx = 0; idx < 32; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if ("solid-ext-audit-diff".equals(id)) {
                foundAuditDiff = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/audit-diff/**");
            }
        }
        assertThat(foundAuditDiff).isTrue();

        List<String> excludes = new ArrayList<>();
        for (int idx = 0; idx < 64; idx++) {
            Object path = gwYaml.getProperty("ateng.cloud.gateway.security.exclude-paths[" + idx + "]");
            if (path == null) {
                break;
            }
            excludes.add(path.toString());
        }
        assertThat(excludes).noneMatch(p -> p.contains("audit-diff"));

        List<String> anonymousOnlyPaths = new ArrayList<>();
        for (int idx = 0; idx < 64; idx++) {
            Object p = gwYaml.getProperty("ateng.cloud.gateway.security.anonymous-only-paths[" + idx + "]");
            if (p == null) {
                break;
            }
            anonymousOnlyPaths.add(p.toString());
        }
        assertThat(anonymousOnlyPaths).noneMatch(p -> p.contains("audit-diff"));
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
