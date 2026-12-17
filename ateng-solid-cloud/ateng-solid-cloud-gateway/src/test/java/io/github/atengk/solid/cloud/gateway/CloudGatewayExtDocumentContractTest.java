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
 * {@code ext-document} Cloud 网关单路由（{@code solid-ext-document}）60 秒响应超时、零匿名/零排除项
 * 及 6 份系统/本地示例/Nacos 配置模板围栏同源契约测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class CloudGatewayExtDocumentContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静态 YAML、Nacos 网关模板与 gateway-routes.json 均须对齐 solid-ext-document 60s 路由与零放行原则")
    void shouldAlignDocument60sRouteAndZeroExclusionsAcrossAllThreeSources() throws IOException {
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

        RouteDefinition document = snapshot.get("solid-ext-document");
        assertThat(document).isNotNull();
        assertThat(document.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(document.getOrder()).isZero();
        assertThat(document.getPredicates()).hasSize(1);
        assertThat(document.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/document/**");
        assertThat(document.getFilters()).extracting(FilterDefinition::getName).doesNotContain("StripPrefix");
        assertThat(document.getMetadata()).containsEntry("response-timeout", 60000);
    }

    @Test
    @DisplayName("6 份单体、系统域、本地示例与 Nacos 模板均须包含成对 DOCUMENT_SHARED_CFG 与 DOCUMENT_CFG 围栏")
    void shouldContainPairedDocumentConfigFencesAcrossAllSixTemplates() throws IOException {
        Path serverRoot = locateServerRoot();
        List<Path> templates = List.of(
                serverRoot.resolve("ateng-solid-bootstrap/src/main/resources/application.yml"),
                serverRoot.resolve("ateng-solid-bootstrap/src/main/resources/application-local.example.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application-local.example.yml"),
                serverRoot.resolve("ateng-solid-cloud/application-cloud-local.example.yml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml")
        );

        for (Path template : templates) {
            String content = Files.readString(template, StandardCharsets.UTF_8);
            assertThat(content)
                    .as("模板缺少成对 DOCUMENT_SHARED_CFG 围栏: %s", template)
                    .contains("# === EXT:DOCUMENT_SHARED_CFG:START ===")
                    .contains("# === EXT:DOCUMENT_SHARED_CFG:END ===");
            assertThat(content)
                    .as("模板缺少成对 DOCUMENT_CFG 围栏: %s", template)
                    .contains("# === EXT:DOCUMENT_CFG:START ===")
                    .contains("# === EXT:DOCUMENT_CFG:END ===");
        }
    }

    private static void assertStaticGatewayYaml(PropertySource<?> gwYaml) {
        boolean foundDocument = false;
        for (int idx = 0; idx < 64; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if ("solid-ext-document".equals(id)) {
                foundDocument = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/document/**");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(60000);
            }
        }
        assertThat(foundDocument).isTrue();

        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.exclude-paths"))
                .noneMatch(p -> p.contains("/document"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .noneMatch(p -> p.contains("/document"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths"))
                .noneMatch(p -> p.contains("/document"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths"))
                .noneMatch(p -> p.contains("/document"));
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
