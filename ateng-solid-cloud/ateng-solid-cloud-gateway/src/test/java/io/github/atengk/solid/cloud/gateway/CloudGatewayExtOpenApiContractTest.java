package io.github.atengk.solid.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cloud 网关零文档聚合直连边界契约与 404 隔离验证测试：
 * 校验网关静态/动态路由零文档前缀、{@code openapi.enabled=false / DISABLED} 锁定、
 * {@code /docs} / {@code /v3/api-docs} / {@code /swagger-ui/index.html} 稳定返回 {@code 404}
 * 以及 {@code deploy/compose/.env.example} 的 {@code EXT:OPENAPI_COMPOSE} 围栏。
 *
 * @author Ateng
 * @since 2026-12-06
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
class CloudGatewayExtOpenApiContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();
    private static final List<String> DOC_PREFIXES = List.of(
            "/swagger-ui",
            "/v3/api-docs",
            "/docs",
            "/doc",
            "/webjars",
            "/swagger-resources"
    );

    @Autowired
    private WebTestClient webTestClient;

    @Test
    @DisplayName("网关应当稳定锁定 openapi=false/DISABLED 且对文档端点全部返回 404")
    void shouldReturn404ForAllDocEndpointsOnGateway() {
        for (String path : List.of("/swagger-ui/index.html", "/v3/api-docs", "/docs", "/doc")) {
            webTestClient.get()
                    .uri(path)
                    .exchange()
                    .expectStatus().isNotFound();
        }
    }

    @Test
    @DisplayName("网关 YAML、Nacos 路由清单与 Compose 环境变量模板应当严守零文档聚合与 EXT:OPENAPI_COMPOSE 围栏")
    void shouldEnforceZeroDocRoutesAndComposeFence() throws IOException {
        Path serverRoot = locateServerRoot();
        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        PropertySource<?> gatewayProd = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application-prod.yml"),
                "gateway-prod"
        );
        PropertySource<?> nacosGateway = loadYaml(
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                "nacos-gateway"
        );

        for (PropertySource<?> ps : List.of(gatewayBase, gatewayProd, nacosGateway)) {
            assertThat(ps.getProperty("ateng.cloud.gateway.openapi.enabled")).isEqualTo(false);
            assertThat(ps.getProperty("ateng.cloud.gateway.openapi.guard-mode")).isEqualTo("DISABLED");
        }

        for (int idx = 0; idx < 64; idx++) {
            Object pred = gatewayBase.getProperty("spring.cloud.gateway.routes[" + idx + "].predicates[0]");
            if (pred == null) {
                break;
            }
            String predStr = String.valueOf(pred);
            assertDoesNotContainDocPrefix(predStr);
        }

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null);
        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();
        for (RouteDefinition route : snapshot.values()) {
            String text = route.getPredicates().toString();
            assertDoesNotContainDocPrefix(text);
        }

        Path envExample = serverRoot.resolve("deploy/compose/.env.example");
        String content = Files.readString(envExample, StandardCharsets.UTF_8);
        int noticeEndIdx = content.indexOf("# === EXT:NOTICE_COMPOSE:END ===");
        int openapiStartIdx = content.indexOf("# === EXT:OPENAPI_COMPOSE:START ===");
        int openapiEndIdx = content.indexOf("# === EXT:OPENAPI_COMPOSE:END ===");
        int cloudSectionIdx = content.indexOf("# 8. Cloud 微服务模式 Nacos 配置");

        assertThat(noticeEndIdx).isGreaterThan(-1);
        assertThat(openapiStartIdx).isGreaterThan(noticeEndIdx);
        assertThat(openapiEndIdx).isGreaterThan(openapiStartIdx);
        assertThat(cloudSectionIdx).isGreaterThan(openapiEndIdx);
        assertThat(content.substring(openapiStartIdx, openapiEndIdx))
                .contains("SOLID_EXT_OPENAPI_ENABLED=false");
    }

    private static void assertDoesNotContainDocPrefix(String predicateText) {
        for (String prefix : DOC_PREFIXES) {
            Pattern boundaryPattern = Pattern.compile(Pattern.quote(prefix) + "(?=$|[^a-zA-Z0-9_-])");
            assertThat(boundaryPattern.matcher(predicateText).find())
                    .as("网关路由谓词 [%s] 不得包含文档前缀 [%s]", predicateText, prefix)
                    .isFalse();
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
