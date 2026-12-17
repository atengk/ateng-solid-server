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
 * {@code ext-ai} Cloud 网关双路由（{@code solid-ext-ai-stream} 与 {@code solid-ext-ai}）、
 * 零匿名放行策略及 6 份系统/本地示例/Nacos 模板围栏与操作日志脱敏三源同源契约测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class CloudGatewayExtAiContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静态 YAML、Nacos 网关模板与 gateway-routes.json 须三处同源对齐 AI 双路由且零匿名放行")
    void shouldAlignExtAiDualRoutesAndZeroExclusionsAcrossThreeSources() throws IOException {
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
            assertThat(rawYaml)
                    .as("网关模板须包含成对 EXT:AI_CFG 围栏: %s", yamlPath.getFileName())
                    .contains("# === EXT:AI_CFG:START ===", "# === EXT:AI_CFG:END ===");
            String stripped = rawYaml.replaceAll("(?s)\\s*# === EXT:AI_CFG:START ===.*?# === EXT:AI_CFG:END ===", "");
            assertThat(stripped)
                    .as("剔除 EXT:AI_CFG 围栏后 %s 仍须保留 routes 与 sa-token 主键", yamlPath.getFileName())
                    .containsPattern("(?m)^      routes:\\s*$")
                    .containsPattern("(?m)^sa-token:\\s*$");
        }

        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();
        assertThat(snapshot.values())
                .noneMatch(route -> route.getPredicates().stream()
                        .anyMatch(p -> "/admin/ext/**".equals(p.getArgs().get("_genkey_0"))));

        RouteDefinition streamRoute = snapshot.get("solid-ext-ai-stream");
        assertThat(streamRoute).isNotNull();
        assertThat(streamRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(streamRoute.getOrder()).isEqualTo(-10);
        assertThat(streamRoute.getPredicates()).hasSize(1);
        assertThat(streamRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/ai/chat/stream");
        assertThat(streamRoute.getFilters()).extracting(FilterDefinition::getName).doesNotContain("StripPrefix");
        assertThat(streamRoute.getMetadata()).containsEntry("response-timeout", 300000);

        RouteDefinition aiRoute = snapshot.get("solid-ext-ai");
        assertThat(aiRoute).isNotNull();
        assertThat(aiRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(aiRoute.getOrder()).isZero();
        assertThat(aiRoute.getPredicates()).hasSize(1);
        assertThat(aiRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/ai/**");
        assertThat(aiRoute.getFilters()).extracting(FilterDefinition::getName).doesNotContain("StripPrefix");
        assertThat(aiRoute.getMetadata()).containsEntry("response-timeout", 60000);
    }

    @Test
    @DisplayName("6 份单体、系统域、本地示例与 Nacos 模板均须包含成对 DOCUMENT_SHARED_CFG/AI_CFG 围栏与凭据脱敏字段")
    void shouldContainPairedDocumentSharedAndAiFencesAcrossAllSixTemplates() throws IOException {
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
                    .contains("# === EXT:DOCUMENT_SHARED_CFG:START ===", "# === EXT:DOCUMENT_SHARED_CFG:END ===");
            assertThat(content)
                    .as("模板缺少成对 EXT:AI_CFG 围栏: %s", template)
                    .contains("# === EXT:AI_CFG:START ===", "# === EXT:AI_CFG:END ===");
        }

        PropertySource<?> nacosSystem = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml"),
                "nacos-system"
        );
        PropertySource<?> cloudSystemBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application.yml"),
                "cloud-system-base"
        );
        for (PropertySource<?> systemSource : List.of(nacosSystem, cloudSystemBase)) {
            assertThat(readList(systemSource, "ateng.boot.web.operate-log.default-exclude-params", 256))
                    .contains("apiKey", "customHeaders", "customHeadersJson");
            assertThat(systemSource.getProperty("ateng.solid.ext.ai.enabled"))
                    .isEqualTo("${SOLID_EXT_AI_ENABLED:false}");
            assertThat(systemSource.getProperty("ateng.solid.ext.ai.vector-store.mode"))
                    .isEqualTo("${SOLID_EXT_AI_VECTOR_MODE:db}");
            assertThat(systemSource.getProperty("ateng.solid.ext.ai.chat.stream-timeout-seconds"))
                    .isEqualTo(300);
        }
    }

    private static void assertStaticGatewayYaml(PropertySource<?> gwYaml) {
        boolean foundStream = false;
        boolean foundBase = false;
        for (int idx = 0; idx < 64; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            Object pred = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]");
            assertThat(String.valueOf(pred)).doesNotContain("/admin/ext/**");
            if ("solid-ext-ai-stream".equals(id)) {
                foundStream = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(-10);
                assertThat(pred).isEqualTo("Path=/admin/ext/ai/chat/stream");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(300000);
            }
            if ("solid-ext-ai".equals(id)) {
                foundBase = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(pred).isEqualTo("Path=/admin/ext/ai/**");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(60000);
            }
        }
        assertThat(foundStream).isTrue();
        assertThat(foundBase).isTrue();

        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.exclude-paths", 64))
                .noneMatch(p -> p.contains("/ai"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths", 64))
                .noneMatch(p -> p.contains("/ai"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths", 64))
                .noneMatch(p -> p.contains("/ai"));
        assertThat(readList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths", 64))
                .noneMatch(p -> p.contains("/ai"));
    }

    private static List<String> readList(PropertySource<?> ps, String prefix, int limit) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < limit; i++) {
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
