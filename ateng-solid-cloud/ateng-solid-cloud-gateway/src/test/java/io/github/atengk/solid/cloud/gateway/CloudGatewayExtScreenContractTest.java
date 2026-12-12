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
 * {@code ext-screen} Cloud 网关三路由（{@code solid-ext-screen-ws}、{@code solid-ext-screen-public}、
 * {@code solid-ext-screen}）、{@code C14 anonymous-only-paths} 与 Nacos 动态路由模板契约测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class CloudGatewayExtScreenContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静动态路由、anonymous-only-paths、ws-ticket=false 与 512KB WS 帧应当三处 1:1 对齐")
    void shouldAlignScreenGatewayRoutesSecurityAndWebSocketBaselineAcrossYamlAndNacos() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadSingleYaml(new ClassPathResource("application.yml"), "gateway-base");
        assertStaticRoutesAndSecurity(gatewayBase);

        Path nacosGatewayPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");
        PropertySource<?> nacosGateway = loadSingleYaml(new FileSystemResource(nacosGatewayPath), "nacos-gateway");
        assertStaticRoutesAndSecurity(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null);
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();

        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();
        assertRoute(snapshot.get("solid-ext-screen-ws"), -10, "/admin/ext/screen/ws");
        assertRoute(snapshot.get("solid-ext-screen-public"), -10, "/public/ext/screen/**");
        assertRoute(snapshot.get("solid-ext-screen"), 0, "/admin/ext/screen/**");
    }

    private static void assertRoute(RouteDefinition route, int expectedOrder, String expectedPath) {
        assertThat(route).isNotNull();
        assertThat(route.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(route.getOrder()).isEqualTo(expectedOrder);
        assertThat(route.getPredicates()).hasSize(1);
        assertThat(route.getPredicates().getFirst().getArgs()).containsEntry("_genkey_0", expectedPath);
    }

    private static void assertStaticRoutesAndSecurity(PropertySource<?> gwYaml) {
        boolean foundWs = false;
        boolean foundPublic = false;
        boolean foundAdmin = false;

        for (int idx = 0; idx < 32; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if ("solid-ext-screen-ws".equals(id)) {
                foundWs = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order")).isEqualTo(-10);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/screen/ws");
            } else if ("solid-ext-screen-public".equals(id)) {
                foundPublic = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order")).isEqualTo(-10);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/public/ext/screen/**");
            } else if ("solid-ext-screen".equals(id)) {
                foundAdmin = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order")).isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/screen/**");
            }
        }
        assertThat(foundWs).isTrue();
        assertThat(foundPublic).isTrue();
        assertThat(foundAdmin).isTrue();

        assertThat(gwYaml.getProperty("ateng.cloud.gateway.websocket.max-frame-payload-length")).isEqualTo("512KB");
        assertThat(gwYaml.getProperty("ateng.cloud.gateway.websocket.proxy-ping")).isEqualTo(true);
        assertThat(gwYaml.getProperty("ateng.cloud.gateway.security.ws-ticket.enabled")).isEqualTo(false);

        List<String> excludes = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            Object val = gwYaml.getProperty("ateng.cloud.gateway.security.exclude-paths[" + i + "]");
            if (val == null) {
                break;
            }
            excludes.add(val.toString());
        }
        assertThat(excludes).noneMatch(p -> p.startsWith("/public/ext/screen") || "/admin/ext/screen/ws".equals(p));

        List<String> anonymousOnly = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            Object val = gwYaml.getProperty("ateng.cloud.gateway.security.anonymous-only-paths[" + i + "]");
            if (val == null) {
                break;
            }
            anonymousOnly.add(val.toString());
        }
        assertThat(anonymousOnly).contains("/admin/ext/screen/ws", "/public/ext/screen/**");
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
