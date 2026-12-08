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
 * {@code ext-job-local} Cloud 网关独立路由（{@code solid-ext-job-local}）、零匿名白名单约束及
 * Nacos 网关/系统配置模板同步契约测试（随扩展裁剪同步剥离）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class CloudGatewayExtJobLocalContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();

    @Test
    @DisplayName("网关静态配置、Nacos 网关与系统模板及动态路由清单应当一致声明 solid-ext-job-local 且零匿名放行")
    void shouldAlignExtJobLocalGatewayRouteAndSystemNacosTemplate() throws IOException {
        Path serverRoot = locateServerRoot();

        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertStaticRouteAndZeroWhitelist(gatewayBase);

        PropertySource<?> nacosGateway = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );
        assertStaticRouteAndZeroWhitelist(nacosGateway);

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null
        );
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();

        RouteDefinition jobLocalRoute = snapshot.get("solid-ext-job-local");
        assertThat(jobLocalRoute).isNotNull();
        assertThat(jobLocalRoute.getUri()).isEqualTo(URI.create("lb://ateng-solid-cloud-system"));
        assertThat(jobLocalRoute.getOrder()).isZero();
        assertThat(jobLocalRoute.getPredicates()).hasSize(1);
        assertThat(jobLocalRoute.getPredicates().getFirst().getArgs())
                .containsEntry("_genkey_0", "/admin/ext/job-local/**");
        assertThat(jobLocalRoute.getFilters()).isEmpty();

        PropertySource<?> nacosSystem = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml"),
                "nacos-system"
        );
        assertThat(nacosSystem.getProperty("ateng.solid.ext.job-local.enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_ENABLED:false}");
        assertThat(nacosSystem.getProperty("ateng.solid.ext.job-local.log-retention-days"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_LOG_RETENTION_DAYS:30}");
        assertThat(nacosSystem.getProperty("ateng.solid.ext.job-local.demo-handler-enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_DEMO_HANDLER_ENABLED:false}");
        assertThat(nacosSystem.getProperty("ateng.boot.job.local.cluster-sync.enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_CLUSTER_SYNC_ENABLED:true}");
    }

    private static void assertStaticRouteAndZeroWhitelist(PropertySource<?> gwYaml) {
        String matchedId = null;
        for (int idx = 0; idx < 14; idx++) {
            Object id = gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].id");
            if ("solid-ext-job-local".equals(id)) {
                matchedId = "solid-ext-job-local";
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].uri"))
                        .isEqualTo("lb://ateng-solid-cloud-system");
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].order"))
                        .isEqualTo(0);
                assertThat(gwYaml.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]"))
                        .isEqualTo("Path=/admin/ext/job-local/**");
            }
        }
        assertThat(matchedId).isEqualTo("solid-ext-job-local");

        for (int idx = 0; idx < 16; idx++) {
            Object path = gwYaml.getProperty("ateng.cloud.gateway.security.exclude-paths[" + idx + "]");
            if (path != null) {
                assertThat(String.valueOf(path)).doesNotStartWith("/admin/ext/job-local");
            }
        }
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
