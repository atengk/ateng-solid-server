package io.github.atengk.solid.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-job} Cloud 网关三源双路由（{@code solid-ext-job-stream} 1800s SSE 长连与 {@code solid-ext-job} 60s）、
 * 控制台静态资源 {@code anonymous-only-paths} 零 API 豁免防线、加解密/验签/XSS 排除、
 * 三壳操作日志敏参脱敏与 {@code EXT:JOB_CFG} 脱壳前置围栏静态契约测试。
 *
 * @author Ateng
 * @since 2027-01-01
 */
class CloudGatewayExtJobContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();
    private static final String STREAM_PATH = "/admin/ext/job/console/ateng-job/api/v1/executions/*/logs/stream";
    private static final String ADMIN_PATH = "/admin/ext/job/**";
    private static final String CONSOLE_EXCLUDE_PATH = "/admin/ext/job/console/**";
    private static final List<String> STATIC_ANONYMOUS_PATHS = List.of(
            "/admin/ext/job/console/ateng-job",
            "/admin/ext/job/console/ateng-job/",
            "/admin/ext/job/console/ateng-job/index.html",
            "/admin/ext/job/console/ateng-job/assets/**",
            "/admin/ext/job/console/ateng-job/favicon.svg",
            "/admin/ext/job/console/ateng-job/embed-sdk.js"
    );
    private static final Pattern JOB_CFG_FENCE = Pattern.compile(
            "(?s)^[ \\t]*# === EXT:JOB_CFG:START ===\\R.*?^[ \\t]*# === EXT:JOB_CFG:END ===\\R?",
            Pattern.MULTILINE
    );

    @Test
    @DisplayName("Cloud 网关三源模板应当 1:1 严格对齐双路由、静态匿名白名单（零 API 豁免）与三处协议排除")
    void shouldAlignExtJobGatewayRoutesAndNacosTemplates() throws IOException {
        Path serverRoot = locateServerRoot();
        Path gatewayBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml");
        Path nacosGwPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml");

        PropertySource<?> gatewayBase = loadYaml(gatewayBasePath, "gateway-base");
        PropertySource<?> nacosGw = loadYaml(nacosGwPath, "nacos-gateway");

        for (PropertySource<?> gwYaml : List.of(gatewayBase, nacosGw)) {
            int streamIdx = findRouteIndexById(gwYaml, "solid-ext-job-stream");
            assertThat(streamIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + streamIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + streamIdx + "].order"))
                    .isEqualTo(-10);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + streamIdx + "].predicates[0]"))
                    .isEqualTo("Path=" + STREAM_PATH);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + streamIdx + "].metadata.response-timeout"))
                    .isEqualTo(1800000);

            int adminIdx = findRouteIndexById(gwYaml, "solid-ext-job");
            assertThat(adminIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminIdx + "].order"))
                    .isEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminIdx + "].predicates[0]"))
                    .isEqualTo("Path=" + ADMIN_PATH);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminIdx + "].metadata.response-timeout"))
                    .isEqualTo(60000);

            // 仅控制台静态资源进入 anonymous-only-paths，绝不允许任何 /api/** 路径绕过网关 Sa-Token 鉴权
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths"))
                    .containsAll(STATIC_ANONYMOUS_PATHS)
                    .noneMatch(p -> p.contains("/admin/ext/job/console/ateng-job/api"));
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.exclude-paths"))
                    .noneMatch(p -> p.contains("/admin/ext/job"));
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.tenant.allow-header-paths"))
                    .noneMatch(p -> p.contains("job"));
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths"))
                    .contains(CONSOLE_EXCLUDE_PATH);
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths"))
                    .contains(CONSOLE_EXCLUDE_PATH);
        }

        // 剥离 EXT:JOB_CFG 围栏后两份网关 YAML 仍合法解析且零 ext-job 残留
        for (Path yamlPath : List.of(gatewayBasePath, nacosGwPath)) {
            String raw = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(countOccurrences(raw, "# === EXT:JOB_CFG:START ===")).isEqualTo(4);
            assertThat(countOccurrences(raw, "# === EXT:JOB_CFG:END ===")).isEqualTo(4);

            String stripped = JOB_CFG_FENCE.matcher(raw).replaceAll("");
            assertThat(stripped)
                    .doesNotContain("solid-ext-job-stream", "/admin/ext/job/console", "/admin/ext/job/**");
            assertThat(Pattern.compile("solid-ext-job(?![-a-z0-9])").matcher(stripped).find())
                    .as("剥离 EXT:JOB_CFG 围栏后不应残留 solid-ext-job 路由（允许共存的 solid-ext-job-local）")
                    .isFalse();
            List<PropertySource<?>> parsed = YAML_LOADER.load(
                    "stripped-" + yamlPath.getFileName(),
                    new ByteArrayResource(stripped.getBytes(StandardCharsets.UTF_8))
            );
            assertThat(parsed).hasSize(1);
        }

        // Nacos 动态路由 gateway-routes.json 1:1 对齐
        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();

        RouteDefinition streamRoute = repository.getRoutesSnapshot().get("solid-ext-job-stream");
        assertThat(streamRoute).isNotNull();
        assertThat(streamRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(streamRoute.getOrder()).isEqualTo(-10);
        assertThat(streamRoute.getPredicates().getFirst().getArgs()).containsEntry("_genkey_0", STREAM_PATH);
        assertThat(streamRoute.getMetadata()).containsEntry("response-timeout", 1800000);

        RouteDefinition adminRoute = repository.getRoutesSnapshot().get("solid-ext-job");
        assertThat(adminRoute).isNotNull();
        assertThat(adminRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(adminRoute.getOrder()).isZero();
        assertThat(adminRoute.getPredicates().getFirst().getArgs()).containsEntry("_genkey_0", ADMIN_PATH);
        assertThat(adminRoute.getMetadata()).containsEntry("response-timeout", 60000);
    }

    @Test
    @DisplayName("单体壳、Cloud 认证壳与 Cloud 系统壳操作日志脱敏清单及 XSS 排除应当全部对齐")
    void shouldAlignOperateLogMaskParamsAndXssExcludeAcrossShells() throws IOException {
        Path serverRoot = locateServerRoot();
        List<Path> operateLogTargets = List.of(
                serverRoot.resolve("ateng-solid-bootstrap/src/main/resources/application.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-auth/src/main/resources/application.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application.yml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-auth.yaml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml")
        );

        for (Path yamlPath : operateLogTargets) {
            PropertySource<?> source = loadYaml(yamlPath, yamlPath.getFileName().toString());
            assertThat(readPropertyList(source, "ateng.boot.web.operate-log.default-exclude-params"))
                    .as("操作日志脱敏清单缺失 ext-job 敏参: %s", yamlPath)
                    .contains("workerHmacSecret", "workerStaticToken", "proxySharedSecret");

            String raw = Files.readString(yamlPath, StandardCharsets.UTF_8);
            assertThat(raw)
                    .contains("# === EXT:JOB_CFG:START ===")
                    .contains("# === EXT:JOB_CFG:END ===");
        }

        List<Path> xssTargets = List.of(
                serverRoot.resolve("ateng-solid-bootstrap/src/main/resources/application.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application.yml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml")
        );
        for (Path yamlPath : xssTargets) {
            PropertySource<?> source = loadYaml(yamlPath, yamlPath.getFileName().toString());
            assertThat(readPropertyList(source, "ateng.boot.web.xss.exclude-urls"))
                    .contains(CONSOLE_EXCLUDE_PATH);
        }
    }

    private static int findRouteIndexById(PropertySource<?> gwYaml, String targetId) {
        for (int idx = 0; idx < 128; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if (targetId.equals(id.toString())) {
                return idx;
            }
        }
        return -1;
    }

    private static List<String> readPropertyList(PropertySource<?> source, String prefix) {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 128; i++) {
            Object val = source.getProperty(prefix + "[" + i + "]");
            if (val == null) {
                break;
            }
            values.add(val.toString());
        }
        return values;
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(token, idx)) >= 0) {
            count++;
            idx += token.length();
        }
        return count;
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
