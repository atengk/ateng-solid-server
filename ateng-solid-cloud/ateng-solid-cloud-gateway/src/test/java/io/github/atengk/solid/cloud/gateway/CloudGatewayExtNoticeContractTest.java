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
 * {@code ext-notice} Cloud 网关双独立路由（{@code solid-ext-notice} 与高优先级长超时 {@code solid-ext-notice-stream}）、
 * Nacos 系统配置模板及 Compose 环境变量围栏专属契约测试（随扩展裁剪同步剥离）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class CloudGatewayExtNoticeContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("Cloud 网关静态配置、Nacos 网关与系统模板及动态路由清单应当完整声明双独立路由与实时锁定基线")
    void shouldAlignExtNoticeGatewayDualRoutesAndNacosTemplates() throws IOException {
        Path serverRoot = locateServerRoot();
        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertStaticDualRoutes(gatewayBase);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null);
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition streamRoute = snapshot.get("solid-ext-notice-stream");
        assertThat(streamRoute).isNotNull();
        assertThat(streamRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(streamRoute.getOrder()).isEqualTo(-10);
        assertThat(streamRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/notice/stream");
        assertThat(streamRoute.getMetadata()).containsEntry("response-timeout", 1800000);

        RouteDefinition noticeRoute = snapshot.get("solid-ext-notice");
        assertThat(noticeRoute).isNotNull();
        assertThat(noticeRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(noticeRoute.getOrder()).isZero();
        assertThat(noticeRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/notice/**");

        PropertySource<?> nacosGw = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );
        assertStaticDualRoutes(nacosGw);

        PropertySource<?> nacosSystem = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml"),
                "nacos-system"
        );
        assertThat(nacosSystem.getProperty("ateng.solid.ext.notice.enabled"))
                .isEqualTo("${SOLID_EXT_NOTICE_ENABLED:false}");
        assertThat(nacosSystem.getProperty("ateng.solid.ext.notice.realtime-enabled"))
                .isEqualTo("${SOLID_EXT_NOTICE_REALTIME_ENABLED:false}");
        // 由 EnvironmentPostProcessor 布尔 OR 推导，Nacos 模板禁硬编码开关
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.enabled")).isNull();
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.sse.enabled")).isNull();
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.websocket.enabled")).isNull();
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.cluster-mode")).isEqualTo("AUTO");
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.coalesce.window")).isEqualTo("300ms");
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.sse.path")).isEqualTo("/admin/ext/notice/stream");
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.sse.default-timeout")).isEqualTo("30m");
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.auth.login-type")).isEqualTo("admin");
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.auth.token-name")).isEqualTo("satoken-admin");
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.auth.allow-anonymous")).isEqualTo(false);
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.cors.allow-credentials")).isEqualTo(false);
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.heartbeat.interval")).isEqualTo("25s");
        assertThat(nacosSystem.getProperty("ateng.boot.realtime.heartbeat.idle-timeout")).isNull();
    }

    @Test
    @DisplayName("deploy/compose/.env.example 应当在 Cloud 段之前通过 EXT:NOTICE_COMPOSE 围栏透传默认关闭变量")
    void shouldExposeExtNoticeComposeFenceBeforeCloudSection() throws IOException {
        Path envExample = locateServerRoot().resolve("deploy/compose/.env.example");
        String content = Files.readString(envExample, StandardCharsets.UTF_8);

        int fileFenceEndIdx = content.indexOf("# === EXT:FILE_COMPOSE:END ===");
        int noticeFenceStartIdx = content.indexOf("# === EXT:NOTICE_COMPOSE:START ===");
        int noticeFenceEndIdx = content.indexOf("# === EXT:NOTICE_COMPOSE:END ===");
        int cloudSectionIdx = content.indexOf("# 8. Cloud 微服务模式 Nacos 配置");

        assertThat(fileFenceEndIdx).isGreaterThan(-1);
        assertThat(noticeFenceStartIdx).isGreaterThan(fileFenceEndIdx);
        assertThat(noticeFenceEndIdx).isGreaterThan(noticeFenceStartIdx);
        assertThat(cloudSectionIdx).isGreaterThan(noticeFenceEndIdx);

        String fenceBlock = content.substring(noticeFenceStartIdx, noticeFenceEndIdx);
        assertThat(fenceBlock)
                .contains("SOLID_EXT_NOTICE_ENABLED=false")
                .contains("SOLID_EXT_NOTICE_REALTIME_ENABLED=false");
    }

    private static void assertStaticDualRoutes(PropertySource<?> gwYaml) {
        String streamId = null;
        String noticeId = null;
        for (int idx = 0; idx < 10; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if ("solid-ext-notice-stream".equals(id)) {
                streamId = "solid-ext-notice-stream";
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(-10);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/notice/stream");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].metadata.response-timeout"))
                        .isEqualTo(1800000);
            } else if ("solid-ext-notice".equals(id)) {
                noticeId = "solid-ext-notice";
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/notice/**");
            }
        }
        assertThat(streamId).isNotNull();
        assertThat(noticeId).isNotNull();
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
