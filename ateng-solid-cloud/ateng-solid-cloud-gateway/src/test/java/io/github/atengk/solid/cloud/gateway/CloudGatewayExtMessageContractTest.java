package io.github.atengk.solid.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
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
 * {@code ext-message} Cloud 网关单路由（{@code solid-ext-message}）、零匿名白名单与 Nacos 动态路由模板三处 1:1 对齐契约测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class CloudGatewayExtMessageContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静动态单路由 solid-ext-message 应当在三处 1:1 对齐且无任何匿名放行路径")
    void shouldAlignExtMessageRouteAcrossYamlAndNacosWithoutAnonymousPaths() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadSingleYaml(new ClassPathResource("application.yml"), "gateway-base");
        assertSingleMessageRoute(gatewayBase);

        Path nacosGatewayPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");
        PropertySource<?> nacosGateway = loadSingleYaml(new FileSystemResource(nacosGatewayPath), "nacos-gateway");
        assertSingleMessageRoute(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null);
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();

        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();
        RouteDefinition messageRoute = snapshot.get("solid-ext-message");
        assertThat(messageRoute).isNotNull();
        assertThat(messageRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(messageRoute.getOrder()).isZero();
        assertThat(messageRoute.getPredicates()).hasSize(1);
        assertThat(messageRoute.getPredicates().getFirst().getArgs()).containsEntry("_genkey_0", "/admin/ext/message/**");
    }

    private static void assertSingleMessageRoute(PropertySource<?> gwYaml) {
        boolean found = false;
        for (int idx = 0; idx < 32; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if ("solid-ext-message".equals(id)) {
                found = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/message/**");
            }
        }
        assertThat(found).isTrue();

        List<String> excludes = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            Object val = gwYaml.getProperty("ateng.cloud.gateway.security.exclude-paths[" + i + "]");
            if (val == null) {
                break;
            }
            excludes.add(val.toString());
        }
        assertThat(excludes).noneMatch(p -> p.contains("/admin/ext/message"));

        List<String> anonymousOnly = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            Object val = gwYaml.getProperty("ateng.cloud.gateway.security.anonymous-only-paths[" + i + "]");
            if (val == null) {
                break;
            }
            anonymousOnly.add(val.toString());
        }
        assertThat(anonymousOnly).noneMatch(p -> p.contains("/admin/ext/message"));
    }

    private static PropertySource<?> loadSingleYaml(org.springframework.core.io.Resource resource, String name)
            throws IOException {
        List<PropertySource<?>> sources = YAML_LOADER.load(name, resource);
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
