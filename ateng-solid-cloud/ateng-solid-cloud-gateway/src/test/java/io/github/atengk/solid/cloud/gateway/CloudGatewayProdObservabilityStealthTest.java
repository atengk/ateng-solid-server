package io.github.atengk.solid.cloud.gateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 生产双 Netty 端口隔离下的可观测安全隐身防御（{@code B28}）、无旁路端点（{@code C10}）
 * 与生产 {@code CORS Fail-Closed} 专项端到端测试。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@SpringBootTest(
        classes = SolidCloudGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "management.server.port=0",
                "management.endpoints.web.exposure.include=health,info,prometheus,atengGateway",
                "management.endpoint.health.show-details=never",
                "management.endpoint.health.group.liveness.show-details=never",
                "management.endpoint.health.group.readiness.show-details=never",
                "ateng.boot.observability.security.lockdown-enabled=true",
                "ateng.boot.observability.security.stealth-mode=true",
                "ateng.boot.observability.security.token=test-prod-actuator-token",
                "ateng.boot.observability.security.allowed-ip-ranges=10.255.255.1",
                "spring.cloud.gateway.globalcors.add-to-simple-url-handler-mapping=false",
                "spring.cloud.gateway.globalcors.cors-configurations[/**].allowed-origins="
        }
)
@ActiveProfiles("test")
class CloudGatewayProdObservabilityStealthTest {

    private static final String ACTUATOR_TOKEN_HEADER = "X-Actuator-Token";
    private static final String TEST_ACTUATOR_TOKEN = "test-prod-actuator-token";

    @Autowired
    private WebTestClient businessPortClient;

    @Autowired
    private Environment environment;

    @Test
    @DisplayName("B28/C10: 独立管理端口未授权访问 /actuator/atengGateway 返回 404，合法 Token 放行且主业务端口不暴露管理端点")
    void shouldStealthRejectUnauthorizedOnSeparateManagementPortAndIsolateBusinessPort() {
        Integer businessPort = environment.getProperty("local.server.port", Integer.class);
        Integer managementPort = environment.getProperty("local.management.port", Integer.class);
        assertThat(businessPort).isNotNull().isPositive();
        assertThat(managementPort).isNotNull().isPositive().isNotEqualTo(businessPort);

        WebTestClient managementClient = WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + managementPort)
                .build();

        managementClient.get()
                .uri("/actuator/atengGateway")
                .exchange()
                .expectStatus().isNotFound();

        managementClient.get()
                .uri("/actuator/atengGateway")
                .header(ACTUATOR_TOKEN_HEADER, TEST_ACTUATOR_TOKEN)
                .exchange()
                .expectStatus().isOk();

        managementClient.get()
                .uri("/actuator/ateng-gateway")
                .header(ACTUATOR_TOKEN_HEADER, TEST_ACTUATOR_TOKEN)
                .exchange()
                .expectStatus().isNotFound();

        businessPortClient.get()
                .uri("/actuator/atengGateway")
                .header(ACTUATOR_TOKEN_HEADER, TEST_ACTUATOR_TOKEN)
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    @DisplayName("应当在独立管理端口隐藏健康详情、开启构建信息、关闭敏感环境信息并维持生产 CORS Fail-Closed")
    void shouldHideHealthDetailsExposeBuildInfoHideEnvInfoAndFailClosedCors() {
        Integer managementPort = environment.getProperty("local.management.port", Integer.class);
        assertThat(managementPort).isNotNull().isPositive();
        WebTestClient managementClient = WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + managementPort)
                .build();

        managementClient.get()
                .uri("/actuator/health/readiness")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP")
                .jsonPath("$.components").doesNotExist();

        assertThat(environment.getProperty("management.info.build.enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("management.info.env.enabled", Boolean.class)).isFalse();

        managementClient.get()
                .uri("/actuator/info")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.build").exists()
                .jsonPath("$.env").doesNotExist();

        businessPortClient.options()
                .uri("/admin/auth/login")
                .header(HttpHeaders.ORIGIN, "http://localhost:28000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }
}
