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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-file} Cloud 网关静态保底路由（{@code solid-ext-file} 与 {@code solid-ext-file-public}）、
 * Nacos 动态路由、公开通道三排除配置、系统模板及 Compose 环境变量围栏专属契约测试（随扩展裁剪同步剥离）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
class CloudGatewayExtFileContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("Cloud 网关三源模板应当按路由 ID 完整声明 solid-ext-file 与 solid-ext-file-public 及公开路径排除")
    void shouldAlignExtFileGatewayRoutesAndNacosTemplates() throws IOException {
        Path serverRoot = locateServerRoot();
        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        PropertySource<?> nacosGw = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );

        for (PropertySource<?> gwYaml : List.of(gatewayBase, nacosGw)) {
            int adminRouteIdx = findRouteIndexById(gwYaml, "solid-ext-file");
            assertThat(adminRouteIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminRouteIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminRouteIdx + "].predicates[0]"))
                    .isEqualTo("Path=/admin/ext/file/**");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + adminRouteIdx + "].metadata.response-timeout"))
                    .isEqualTo(60000);

            int publicRouteIdx = findRouteIndexById(gwYaml, "solid-ext-file-public");
            assertThat(publicRouteIdx).isGreaterThanOrEqualTo(0);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].uri"))
                    .isEqualTo("lb://ateng-solid-cloud-system");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].order"))
                    .isEqualTo(-10);
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].predicates[0]"))
                    .isEqualTo("Path=/public/ext/file/share/**");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].filters[0].name"))
                    .isEqualTo("RequestRateLimiter");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].filters[0].args.key-resolver"))
                    .isEqualTo("#{@ipKeyResolver}");
            assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + publicRouteIdx + "].metadata.response-timeout"))
                    .isEqualTo(15000);

            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.security.anonymous-only-paths"))
                    .contains("/public/ext/file/share/**");
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.crypto.exclude-paths"))
                    .contains("/public/ext/file/share/**");
            assertThat(readPropertyList(gwYaml, "ateng.cloud.gateway.sign.exclude-paths"))
                    .contains("/public/ext/file/share/**");
        }

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null);
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        assertThat(repository.getRouteCount()).isGreaterThanOrEqualTo(5);

        RouteDefinition extFileDynamicRoute = repository.getRoutesSnapshot().get("solid-ext-file");
        assertThat(extFileDynamicRoute).isNotNull();
        assertThat(extFileDynamicRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(extFileDynamicRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/file/**");
        assertThat(extFileDynamicRoute.getMetadata()).containsEntry("response-timeout", 60000);

        RouteDefinition extFilePublicDynamicRoute = repository.getRoutesSnapshot().get("solid-ext-file-public");
        assertThat(extFilePublicDynamicRoute).isNotNull();
        assertThat(extFilePublicDynamicRoute.getOrder()).isEqualTo(-10);
        assertThat(extFilePublicDynamicRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(extFilePublicDynamicRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/public/ext/file/share/**");
        assertThat(extFilePublicDynamicRoute.getFilters()).hasSize(1);
        assertThat(extFilePublicDynamicRoute.getFilters().getFirst().getName()).isEqualTo("RequestRateLimiter");
        assertThat(extFilePublicDynamicRoute.getFilters().getFirst().getArgs())
                .containsEntry("key-resolver", "#{@ipKeyResolver}");
        assertThat(extFilePublicDynamicRoute.getMetadata()).containsEntry("response-timeout", 15000);

        PropertySource<?> nacosSystem = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml"),
                "nacos-system"
        );
        assertThat(nacosSystem.getProperty("ateng.solid.ext.file.enabled"))
                .isEqualTo("${SOLID_EXT_FILE_ENABLED:false}");
        assertThat(nacosSystem.getProperty("ateng.solid.ext.file.public-base-url"))
                .isEqualTo("${SOLID_EXT_FILE_PUBLIC_BASE_URL:}");
    }

    @Test
    @DisplayName("deploy/compose/.env.example 应当在 Cloud 段之前通过 EXT:FILE_COMPOSE 围栏透传 ext-file 变量")
    void shouldExposeExtFileComposeFenceBeforeCloudSection() throws IOException {
        Path envExample = locateServerRoot().resolve("deploy/compose/.env.example");
        String content = Files.readString(envExample, StandardCharsets.UTF_8);

        int presignIdx = content.indexOf("SOLID_S3_PRESIGN_ENDPOINT=");
        int fenceStartIdx = content.indexOf("# === EXT:FILE_COMPOSE:START ===");
        int fenceEndIdx = content.indexOf("# === EXT:FILE_COMPOSE:END ===");
        int cloudSectionIdx = content.indexOf("# 8. Cloud 微服务模式 Nacos 配置");

        assertThat(presignIdx).isGreaterThan(-1);
        assertThat(fenceStartIdx).isGreaterThan(presignIdx);
        assertThat(fenceEndIdx).isGreaterThan(fenceStartIdx);
        assertThat(cloudSectionIdx).isGreaterThan(fenceEndIdx);

        String fenceBlock = content.substring(fenceStartIdx, fenceEndIdx);
        assertThat(fenceBlock)
                .contains("SOLID_EXT_FILE_ENABLED=false")
                .contains("SOLID_EXT_FILE_PUBLIC_BASE_URL=");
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
        for (int i = 0; i < 64; i++) {
            Object val = source.getProperty(prefix + "[" + i + "]");
            if (val == null) {
                break;
            }
            values.add(val.toString());
        }
        return values;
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
