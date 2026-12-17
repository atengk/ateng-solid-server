package io.github.atengk.solid.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.filter.FilterDefinition;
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
 * {@code ext-pay} Cloud 网关双路由（{@code solid-ext-pay-notify} / {@code solid-ext-pay-admin}）与
 * 四重零篡改排除项三源同源配置契约测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class CloudGatewayExtPayContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("静态 YAML、Nacos 网关模板与 gateway-routes.json 均须对齐支付双路由、限流与四重零篡改排除项")
    void shouldAlignPayDualRoutesAndZeroTamperExclusionsAcrossThreeSources() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertStaticGatewayYaml(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );
        assertStaticGatewayYaml(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition notifyRoute = snapshot.get("solid-ext-pay-notify");
        assertThat(notifyRoute).isNotNull();
        assertThat(notifyRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(notifyRoute.getOrder()).isEqualTo(-10);
        assertThat(notifyRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/public/ext/pay/notify/**");
        assertThat(notifyRoute.getMetadata()).containsEntry("response-timeout", 15000);
        FilterDefinition rateLimit = notifyRoute.getFilters().stream()
                .filter(f -> "RequestRateLimiter".equals(f.getName()))
                .findFirst()
                .orElseThrow();
        assertThat(rateLimit.getArgs())
                .containsEntry("key-resolver", "#{@apiKeyResolver}")
                .containsEntry("redis-rate-limiter.replenishRate", "50")
                .containsEntry("redis-rate-limiter.burstCapacity", "150");

        RouteDefinition adminRoute = snapshot.get("solid-ext-pay-admin");
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(adminRoute.getOrder()).isZero();
        assertThat(adminRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/pay/**");
        assertThat(adminRoute.getMetadata()).containsEntry("response-timeout", 30000);
    }

    private static void assertStaticGatewayYaml(PropertySource<?> gwYaml) {
        boolean foundNotify = false;
        boolean foundAdmin = false;
        for (int idx = 0; idx < 64; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if ("solid-ext-pay-notify".equals(id)) {
                foundNotify = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(-10);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/public/ext/pay/notify/**");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(15000);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].filters[0].name"))
                        .isEqualTo("RequestRateLimiter");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].filters[0].args.key-resolver"))
                        .isEqualTo("#{@apiKeyResolver}");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].filters[0].args.redis-rate-limiter.replenishRate"))
                        .isEqualTo("${SOLID_EXT_PAY_NOTIFY_GW_REPLENISH:50}");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].filters[0].args.redis-rate-limiter.burstCapacity"))
                        .isEqualTo("${SOLID_EXT_PAY_NOTIFY_GW_BURST:150}");
            }
            if ("solid-ext-pay-admin".equals(id)) {
                foundAdmin = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/pay/**");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(30000);
            }
        }
        assertThat(foundNotify).isTrue();
        assertThat(foundAdmin).isTrue();

        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.exclude-paths"))
                .noneMatch(p -> p.contains("/pay"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains("/public/ext/pay/notify/**")
                .noneMatch(p -> p.contains("/admin/ext/pay"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths"))
                .contains("/public/ext/pay/notify/**")
                .noneMatch(p -> p.contains("/admin/ext/pay"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths"))
                .contains("/public/ext/pay/notify/**")
                .noneMatch(p -> p.contains("/admin/ext/pay"));
    }

    private static List<String> readList(PropertySource<?> ps, String prefix) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            Object val = ps.getProperty(prefix + "[" + i + "]");
            if (val == null) {
                break;
            }
            list.add(val.toString());
        }
        return list;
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
