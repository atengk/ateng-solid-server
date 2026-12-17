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
 * {@code ext-i18n} Cloud 网关双路由（{@code solid-ext-i18n-public} / {@code solid-ext-i18n}）与
 * 匿名/加解密/验签排除项三源同源配置契约测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class CloudGatewayExtI18nContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("静态 YAML、Nacos 网关模板与 gateway-routes.json 须三处同源对齐双路由与排除策略及安全围栏")
    void shouldAlignI18nDualRoutesAndExclusionsAcrossThreeSources() throws IOException {
        Path serverRoot = locateServerRoot();
        Path gwBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml");
        Path gwNacosPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");
        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");

        PropertySource<?> gatewayBase = loadYaml(gwBasePath, "gateway-base");
        assertStaticGatewayYaml(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(gwNacosPath, "nacos-gateway");
        assertStaticGatewayYaml(nacosGateway);

        for (Path yamlPath : List.of(gwBasePath, gwNacosPath)) {
            String rawYaml = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(rawYaml).contains("# === EXT:I18N_CFG:START ===", "# === EXT:I18N_CFG:END ===");
            String stripped = rawYaml.replaceAll("(?s)\\s*# === EXT:I18N_CFG:START ===.*?# === EXT:I18N_CFG:END ===", "");
            assertThat(stripped)
                    .as("剔除 EXT:I18N_CFG 围栏后 %s 仍须保留 exclude-paths、crypto 与 sign 父键", yamlPath.getFileName())
                    .containsPattern("(?m)^        exclude-paths:\\s*$")
                    .containsPattern("(?m)^      crypto:\\s*$")
                    .containsPattern("(?m)^      sign:\\s*$");
        }

        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();
        assertThat(snapshot.values())
                .noneMatch(route -> route.getPredicates().stream()
                        .anyMatch(p -> "/admin/ext/**".equals(p.getArgs().get("_genkey_0"))));

        RouteDefinition publicRoute = snapshot.get("solid-ext-i18n-public");
        assertThat(publicRoute).isNotNull();
        assertThat(publicRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(publicRoute.getOrder()).isEqualTo(-10);
        assertThat(publicRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/public/ext/i18n/**");
        assertThat(publicRoute.getMetadata()).containsEntry("response-timeout", 15000);

        RouteDefinition adminRoute = snapshot.get("solid-ext-i18n");
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(adminRoute.getOrder()).isZero();
        assertThat(adminRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/i18n/**");
        assertThat(adminRoute.getMetadata()).containsEntry("response-timeout", 30000);
    }

    private static void assertStaticGatewayYaml(PropertySource<?> gwYaml) {
        boolean foundPublic = false;
        boolean foundAdmin = false;
        for (int idx = 0; idx < 64; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            Object pred = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]");
            assertThat(String.valueOf(pred)).doesNotContain("/admin/ext/**");
            if ("solid-ext-i18n-public".equals(id)) {
                foundPublic = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(-10);
                assertThat(pred).isEqualTo("Path=/public/ext/i18n/**");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(15000);
            }
            if ("solid-ext-i18n".equals(id)) {
                foundAdmin = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(pred).isEqualTo("Path=/admin/ext/i18n/**");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(30000);
            }
        }
        assertThat(foundPublic).isTrue();
        assertThat(foundAdmin).isTrue();

        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.exclude-paths"))
                .contains("/public/ext/i18n/**")
                .noneMatch(p -> p.contains("/admin/ext/i18n"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .noneMatch(p -> p.contains("/i18n"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths"))
                .contains("/public/ext/i18n/**")
                .noneMatch(p -> p.contains("/admin/ext/i18n"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths"))
                .contains("/public/ext/i18n/**")
                .noneMatch(p -> p.contains("/admin/ext/i18n"));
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
