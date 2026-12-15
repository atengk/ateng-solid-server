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
 * {@code ext-task-center} Cloud 网关路由（{@code solid-ext-task-center}）与本地存储核内下载路由
 * （{@code solid-storage-local}）60 秒响应超时三处同源配置契约测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class CloudGatewayExtTaskCenterContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静态 YAML、Nacos 网关模板与 gateway-routes.json 均须对齐 60s 路由与零匿名白名单")
    void shouldAlignTaskCenterAndLocalStorage60sRoutesAcrossAllThreeSources() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertStaticRoutes(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );
        assertStaticRoutes(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition localStorage = snapshot.get("solid-storage-local");
        assertThat(localStorage).isNotNull();
        assertThat(localStorage.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(localStorage.getMetadata()).containsEntry("response-timeout", 60000);

        RouteDefinition taskCenter = snapshot.get("solid-ext-task-center");
        assertThat(taskCenter).isNotNull();
        assertThat(taskCenter.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(taskCenter.getOrder()).isZero();
        assertThat(taskCenter.getPredicates()).hasSize(1);
        assertThat(taskCenter.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/task-center/**");
        assertThat(taskCenter.getMetadata()).containsEntry("response-timeout", 60000);
    }

    private static void assertStaticRoutes(PropertySource<?> gwYaml) {
        boolean foundLocalStorage = false;
        boolean foundTaskCenter = false;
        for (int idx = 0; idx < 32; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if (id == null) {
                break;
            }
            if ("solid-storage-local".equals(id)) {
                foundLocalStorage = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/storage/local/download");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(60000);
            } else if ("solid-ext-task-center".equals(id)) {
                foundTaskCenter = true;
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/task-center/**");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(60000);
            }
        }
        assertThat(foundLocalStorage).isTrue();
        assertThat(foundTaskCenter).isTrue();

        List<String> excludes = new ArrayList<>();
        for (int idx = 0; idx < 64; idx++) {
            Object path = gwYaml.getProperty("ateng.cloud.gateway.security.exclude-paths[" + idx + "]");
            if (path == null) {
                break;
            }
            excludes.add(path.toString());
        }
        assertThat(excludes).noneMatch(p -> p.contains("task-center"));

        List<String> anonymousOnlyPaths = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            Object p = gwYaml.getProperty("ateng.cloud.gateway.security.anonymous-only-paths[" + i + "]");
            if (p == null) {
                break;
            }
            anonymousOnlyPaths.add(p.toString());
        }
        assertThat(anonymousOnlyPaths).noneMatch(p -> p.contains("task-center"));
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
