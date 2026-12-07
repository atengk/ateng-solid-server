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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-auth-otp} Cloud 网关独立路由（{@code solid-ext-auth-otp}）与匿名发码白名单
 * 三处同源配置契约测试（随扩展裁剪同步剥离）。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class CloudGatewayExtAuthOtpContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静态配置、Nacos 网关模板与动态路由清单应当一致声明 solid-ext-auth-otp 路由与 /send 匿名白名单")
    void shouldAlignSolidExtAuthOtpRouteAndWhitelistAcrossGatewayTemplates() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertStaticRouteAndWhitelist(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );
        assertStaticRouteAndWhitelist(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition otpRoute = snapshot.get("solid-ext-auth-otp");
        assertThat(otpRoute).isNotNull();
        assertThat(otpRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-auth"));
        assertThat(otpRoute.getOrder()).isZero();
        assertThat(otpRoute.getPredicates()).hasSize(1);
        assertThat(otpRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/auth-otp/**");
        assertThat(otpRoute.getFilters()).isEmpty();
    }

    private static void assertStaticRouteAndWhitelist(PropertySource<?> gwYaml) {
        String matchedId = null;
        for (int idx = 0; idx < 12; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if ("solid-ext-auth-otp".equals(id)) {
                matchedId = "solid-ext-auth-otp";
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-auth");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/auth-otp/**");
            }
        }
        assertThat(matchedId).isEqualTo("solid-ext-auth-otp");

        boolean foundWhitelist = false;
        for (int idx = 0; idx < 16; idx++) {
            Object path = gwYaml.getProperty("ateng.cloud.gateway.security.exclude-paths[" + idx + "]");
            if ("/admin/ext/auth-otp/send".equals(path)) {
                foundWhitelist = true;
                break;
            }
        }
        assertThat(foundWhitelist).isTrue();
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
