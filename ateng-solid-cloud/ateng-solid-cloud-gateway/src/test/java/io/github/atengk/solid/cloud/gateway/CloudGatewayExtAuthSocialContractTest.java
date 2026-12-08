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
 * {@code ext-auth-social} Cloud 网关高优先级双路由（{@code solid-ext-auth-social-bindings} 与
 * {@code solid-ext-auth-social}）及匿名白名单三处同源配置契约测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class CloudGatewayExtAuthSocialContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静态配置、Nacos 网关模板与动态路由清单应当 1:1 对齐社交双路由与精准双匿名白名单")
    void shouldAlignDualSocialRoutesAndWhitelistAcrossGatewayTemplates() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertStaticRoutesAndWhitelist(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );
        assertStaticRoutesAndWhitelist(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition bindingsRoute = snapshot.get("solid-ext-auth-social-bindings");
        assertThat(bindingsRoute).isNotNull();
        assertThat(bindingsRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(bindingsRoute.getOrder()).isEqualTo(-10);
        assertThat(bindingsRoute.getPredicates()).hasSize(1);
        assertThat(bindingsRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/auth-social/bindings/**");

        RouteDefinition authRoute = snapshot.get("solid-ext-auth-social");
        assertThat(authRoute).isNotNull();
        assertThat(authRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-auth"));
        assertThat(authRoute.getOrder()).isZero();
        assertThat(authRoute.getPredicates()).hasSize(1);
        assertThat(authRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/auth-social/**");
    }

    private static void assertStaticRoutesAndWhitelist(PropertySource<?> gwYaml) {
        boolean foundBindings = false;
        boolean foundAuth = false;
        for (int idx = 0; idx < 24; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if ("solid-ext-auth-social-bindings".equals(id)) {
                foundBindings = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(-10);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/auth-social/bindings/**");
            } else if ("solid-ext-auth-social".equals(id)) {
                foundAuth = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-auth");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/auth-social/**");
            }
        }
        assertThat(foundBindings).isTrue();
        assertThat(foundAuth).isTrue();

        List<String> excludes = new ArrayList<>();
        for (int idx = 0; idx < 24; idx++) {
            Object path = gwYaml.getProperty("ateng.cloud.gateway.security.exclude-paths[" + idx + "]");
            if (path == null) {
                break;
            }
            excludes.add(path.toString());
        }
        assertThat(excludes).contains("/admin/ext/auth-social/authorize", "/admin/ext/auth-social/callback");
        assertThat(excludes).noneMatch(p -> p.contains("/bindings"));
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
