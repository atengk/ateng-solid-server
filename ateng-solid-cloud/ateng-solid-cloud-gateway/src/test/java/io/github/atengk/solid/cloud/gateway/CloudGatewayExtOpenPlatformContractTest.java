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
 * {@code ext-open-platform} Cloud 网关双路由（{@code solid-ext-open-platform-admin} 与
 * {@code solid-ext-open-platform-ingress}）、{@code C14 anonymous-only-paths} 与
 * {@code C15 HeaderKeyResolver} 三处同源配置契约测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class CloudGatewayExtOpenPlatformContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静态配置、Nacos 网关模板与动态路由清单应当 1:1 对齐开放平台双路由、C14 匿名通道与 C15 限流配置")
    void shouldAlignDualOpenPlatformRoutesAndAnonymousOnlyChannelAcrossTemplates() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertStaticRoutesAndSecurity(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );
        assertStaticRoutesAndSecurity(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition adminRoute = snapshot.get("solid-ext-open-platform-admin");
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(adminRoute.getOrder()).isZero();
        assertThat(adminRoute.getPredicates()).hasSize(1);
        assertThat(adminRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/open-platform/**");

        RouteDefinition ingressRoute = snapshot.get("solid-ext-open-platform-ingress");
        assertThat(ingressRoute).isNotNull();
        assertThat(ingressRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(ingressRoute.getOrder()).isZero();
        assertThat(ingressRoute.getPredicates()).hasSize(1);
        assertThat(ingressRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/open/**");
        assertThat(ingressRoute.getFilters()).hasSize(1);
        assertThat(ingressRoute.getFilters().getFirst().getName()).isEqualTo("RequestRateLimiter");
        assertThat(ingressRoute.getFilters().getFirst().getArgs())
                .containsEntry("key-resolver", "#{@headerKeyResolver}");
    }

    private static void assertStaticRoutesAndSecurity(PropertySource<?> gwYaml) {
        boolean foundAdmin = false;
        boolean foundIngress = false;
        for (int idx = 0; idx < 32; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if ("solid-ext-open-platform-admin".equals(id)) {
                foundAdmin = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/open-platform/**");
            } else if ("solid-ext-open-platform-ingress".equals(id)) {
                foundIngress = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/open/**");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].filters[0].name"))
                        .isEqualTo("RequestRateLimiter");
                assertThat(gwYaml.getProperty(
                        "spring.cloud.gateway.routes[" + idx + "].filters[0].args.key-resolver"))
                        .isEqualTo("#{@headerKeyResolver}");
            }
        }
        assertThat(foundAdmin).isTrue();
        assertThat(foundIngress).isTrue();

        assertThat(gwYaml.getProperty("ateng.cloud.gateway.rate-limiter.header-name")).isEqualTo("X-App-Key");
        assertThat(gwYaml.getProperty("ateng.cloud.gateway.rate-limiter.header-fallback-to-ip")).isEqualTo(true);

        List<String> excludes = new ArrayList<>();
        for (int idx = 0; idx < 32; idx++) {
            Object path = gwYaml.getProperty("ateng.cloud.gateway.security.exclude-paths[" + idx + "]");
            if (path == null) {
                break;
            }
            excludes.add(path.toString());
        }
        assertThat(excludes).noneMatch(p -> p.startsWith("/open"));

        List<String> anonymousOnlyPaths = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            Object p = gwYaml.getProperty("ateng.cloud.gateway.security.anonymous-only-paths[" + i + "]");
            if (p == null) {
                break;
            }
            anonymousOnlyPaths.add(p.toString());
        }
        assertThat(anonymousOnlyPaths).contains("/open/**");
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
