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
 * {@code ext-member} Cloud 网关三路由、{@code C26} 路径级匿名租户头、
 * {@code login-type-mappings.app} 与精确 9 项匿名排除路径三源同源配置契约测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class CloudGatewayExtMemberContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    private static final List<String> EXPECTED_ANON_PATHS = List.of(
            "/app/auth/boot-config",
            "/app/auth/tenants",
            "/app/auth/wx-mp/login",
            "/app/auth/wx-app/login",
            "/app/auth/apple/login",
            "/app/auth/sms/send",
            "/app/auth/sms/login",
            "/app/auth/mock/login",
            "/app/auth/app-version/check"
    );

    @Test
    @DisplayName("静态 YAML、Nacos 网关模板与 gateway-routes.json 须三处同源对齐 3 路由与安全围栏")
    void shouldAlignMemberRoutesMappingsAndC26AcrossThreeSources() throws IOException {
        Path serverRoot = locateServerRoot();
        Path gwBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml");
        Path gwNacosPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");
        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");

        assertStaticGatewayYaml(loadYaml(gwBasePath, "gateway-base"));
        assertStaticGatewayYaml(loadYaml(gwNacosPath, "nacos-gateway"));

        for (Path yamlPath : List.of(gwBasePath, gwNacosPath)) {
            String rawYaml = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(rawYaml).contains("# === EXT:MEMBER_CFG:START ===", "# === EXT:MEMBER_CFG:END ===");
            String stripped = rawYaml.replaceAll("(?s)\\s*# === EXT:MEMBER_CFG:START ===.*?# === EXT:MEMBER_CFG:END ===", "");
            assertThat(stripped)
                    .as("剔除 EXT:MEMBER_CFG 围栏后 %s 仍须保留 routes、login-type-mappings、exclude-paths 与 tenant 父键",
                            yamlPath.getFileName())
                    .containsPattern("(?m)^      routes:\\s*$")
                    .containsPattern("(?m)^        login-type-mappings:\\s*$")
                    .containsPattern("(?m)^        exclude-paths:\\s*$")
                    .containsPattern("(?m)^      tenant:\\s*$");
        }

        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        assertRoute(snapshot.get("solid-ext-member-app-auth"), "lb://ateng-solid-cloud-auth", 0, "/app/auth/**", null);
        assertRoute(snapshot.get("solid-ext-member-app"), "lb://ateng-solid-cloud-system", 0, "/app/member/**", 30000);
        assertRoute(snapshot.get("solid-ext-member-admin"), "lb://ateng-solid-cloud-system", 0, "/admin/ext/member/**", 30000);
    }

    private static void assertRoute(
            RouteDefinition route,
            String expectedUri,
            int expectedOrder,
            String expectedPath,
            Integer expectedTimeout
    ) {
        assertThat(route).isNotNull();
        assertThat(route.getUri()).isEqualTo(URI.create(expectedUri));
        assertThat(route.getOrder()).isEqualTo(expectedOrder);
        assertThat(route.getPredicates().getFirst().getArgs()).containsEntry("_genkey_0", expectedPath);
        assertThat(route.getFilters()).extracting(FilterDefinition::getName).doesNotContain("StripPrefix");
        if (expectedTimeout != null) {
            assertThat(route.getMetadata()).containsEntry("response-timeout", expectedTimeout);
        }
    }

    private static void assertStaticGatewayYaml(PropertySource<?> gwYaml) {
        assertThat(gwYaml.getProperty("sa-token.dynamic-active-timeout")).isEqualTo(true);
        assertThat(gwYaml.getProperty("ateng.cloud.gateway.tenant.allow-header")).isEqualTo(false);
        assertThat(readList(gwYaml, "ateng.cloud.gateway.tenant.allow-header-paths")).containsExactly("/app/**");
        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.login-type-mappings.app")).containsExactly("/app/**");

        List<String> excludes = readList(gwYaml, "ateng.cloud.gateway.security.exclude-paths");
        assertThat(excludes)
                .containsAll(EXPECTED_ANON_PATHS)
                .doesNotContain("/app/auth/logout")
                .noneMatch(p -> p.startsWith("/app/member") || p.startsWith("/admin/ext/member"));

        boolean foundAppAuth = false;
        boolean foundAppMember = false;
        boolean foundAdminMember = false;
        for (int idx = 0; idx < 64; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            Object uri = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri");
            Object pred = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]");
            Object timeout = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout");
            if ("solid-ext-member-app-auth".equals(id)) {
                foundAppAuth = true;
                assertThat(uri).isEqualTo("lb://ateng-solid-cloud-auth");
                assertThat(pred).isEqualTo("Path=/app/auth/**");
            } else if ("solid-ext-member-app".equals(id)) {
                foundAppMember = true;
                assertThat(uri).isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(pred).isEqualTo("Path=/app/member/**");
                assertThat(timeout).isEqualTo(30000);
            } else if ("solid-ext-member-admin".equals(id)) {
                foundAdminMember = true;
                assertThat(uri).isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(pred).isEqualTo("Path=/admin/ext/member/**");
                assertThat(timeout).isEqualTo(30000);
            }
        }
        assertThat(foundAppAuth).isTrue();
        assertThat(foundAppMember).isTrue();
        assertThat(foundAdminMember).isTrue();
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
