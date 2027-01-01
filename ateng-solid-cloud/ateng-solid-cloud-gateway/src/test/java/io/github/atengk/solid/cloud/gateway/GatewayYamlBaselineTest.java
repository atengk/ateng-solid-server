package io.github.atengk.solid.cloud.gateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-cloud-gateway} 五档环境 YAML 配置基线静态契约测试，
 * 独立校验主干路由、Sa-Token 收敛、{@code C9/C10/B28} 参数、{@code globalcors} 与生产 Fail-Fast。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class GatewayYamlBaselineTest {

    @Test
    @DisplayName("五档 YAML 配置应当严格对齐路由、鉴权、super_admin、CORS、C9/C10/B28 及 Fail-Fast 基线")
    void shouldMatchFiveProfileYamlBaseline() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");
        assertBaseRuntimeAndRoutes(base);
        assertBaseSecurityAndObservability(base);
        assertDevYaml(loadSingleYaml(loader, "dev", "application-dev.yml"));
        assertTestYaml(loadSingleYaml(loader, "test", "application-test.yml"));
        assertProdYaml(loadSingleYaml(loader, "prod", "application-prod.yml"));
        assertExampleYaml(loadSingleYaml(loader, "example", "application-local.example.yml"));
    }

    private static PropertySource<?> loadSingleYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static void assertBaseRuntimeAndRoutes(PropertySource<?> base) {
        assertThat(base.getProperty("spring.config.import")).isNull();
        assertThat(base.getProperty("spring.application.name")).isEqualTo("ateng-solid-cloud-gateway");
        assertThat(base.getProperty("server.port")).isEqualTo("${SOLID_GATEWAY_PORT:28100}");
        assertThat(base.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(base.getProperty("spring.main.web-application-type")).isEqualTo("reactive");
        assertThat(base.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("20s");
        assertThat(base.getProperty("ateng.cloud.nacos.drain-timeout")).isEqualTo("5s");

        assertThat(base.getProperty("spring.cloud.gateway.routes[0].id")).isEqualTo("solid-auth");
        assertThat(base.getProperty("spring.cloud.gateway.routes[0].uri")).isEqualTo("lb://ateng-solid-cloud-auth");
        assertThat(base.getProperty("spring.cloud.gateway.routes[0].predicates[0]")).isEqualTo("Path=/admin/auth/**");
        assertThat(base.getProperty("spring.cloud.gateway.routes[1].id")).isEqualTo("solid-system");
        assertThat(base.getProperty("spring.cloud.gateway.routes[1].uri")).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(base.getProperty("spring.cloud.gateway.routes[1].predicates[0]")).isEqualTo("Path=/admin/system/**");
        assertThat(base.getProperty("spring.cloud.gateway.routes[2].id")).isEqualTo("solid-storage-local");
        assertThat(base.getProperty("spring.cloud.gateway.routes[2].uri")).isEqualTo("lb://ateng-solid-cloud-system");
        assertThat(base.getProperty("spring.cloud.gateway.routes[2].predicates[0]"))
                .isEqualTo("Path=/storage/local/download");
        assertThat(base.getProperty("spring.cloud.gateway.routes[2].metadata.response-timeout"))
                .isEqualTo(60000);
        assertThat(base.getProperty("ateng.cloud.gateway.dynamic-route.enabled"))
                .isEqualTo("${SOLID_GATEWAY_DYNAMIC_ROUTE_ENABLED:true}");
    }

    private static void assertBaseSecurityAndObservability(PropertySource<?> base) {
        assertThat(base.getProperty("sa-token.token-name")).isEqualTo("satoken");
        assertThat(base.getProperty("sa-token.active-timeout"))
                .isEqualTo("${SOLID_GATEWAY_SATOKEN_ACTIVE_TIMEOUT_SECONDS:1800}");
        assertThat(base.getProperty("sa-token.dynamic-active-timeout")).isEqualTo(true);
        assertThat(base.getProperty("ateng.cloud.gateway.security.trusted-proxy-count"))
                .isEqualTo("${SOLID_GATEWAY_TRUSTED_PROXY_COUNT:1}");
        assertThat(base.getProperty("ateng.cloud.gateway.security.default-login-type")).isEqualTo("admin");
        assertThat(base.getProperty("ateng.cloud.gateway.security.login-type-mappings.admin[0]")).isEqualTo("/admin/**");
        // === EXT:MEMBER_CFG:START ===
        assertThat(base.getProperty("ateng.cloud.gateway.security.login-type-mappings.app[0]")).isEqualTo("/app/**");
        // === EXT:MEMBER_CFG:END ===
        List<String> expectedExcludePaths = List.of(
                "/admin/auth/login-config",
                "/admin/auth/captcha",
                "/admin/auth/login",
                "/storage/local/download",
                "/admin/ext/auth-otp/send",
                "/admin/ext/auth-social/authorize",
                "/admin/ext/auth-social/callback",
                "/admin/ext/auth-mfa/setup/**",
                "/public/ext/i18n/**",
                "/app/auth/boot-config",
                "/app/auth/tenants",
                "/app/auth/wx-mp/login",
                "/app/auth/wx-app/login",
                "/app/auth/apple/login",
                "/app/auth/sms/send",
                "/app/auth/sms/login",
                "/app/auth/mock/login",
                "/app/auth/app-version/check",
                "/app/mall/public/**"
        );
        for (int i = 0; i < expectedExcludePaths.size(); i++) {
            assertThat(base.getProperty("ateng.cloud.gateway.security.exclude-paths[" + i + "]"))
                    .isEqualTo(expectedExcludePaths.get(i));
        }
        assertThat(base.getProperty("ateng.cloud.gateway.security.exclude-paths[" + expectedExcludePaths.size() + "]"))
                .isNull();
        // === EXT:MALL_CFG:START ===
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .doesNotContain("/app/mall/public/**");
        // === EXT:MALL_CFG:END ===
        // === EXT:OPEN_PLATFORM_CFG:START ===
        assertThat(expectedExcludePaths).doesNotContain("/open/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains("/open/**");
        // === EXT:OPEN_PLATFORM_CFG:END ===
        // === EXT:SCREEN_CFG:START ===
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains("/admin/ext/screen/ws", "/public/ext/screen/**");
        assertThat(base.getProperty("ateng.cloud.gateway.security.ws-ticket.enabled")).isEqualTo(false);
        assertThat(base.getProperty("ateng.cloud.gateway.websocket.max-frame-payload-length")).isEqualTo("512KB");
        assertThat(base.getProperty("ateng.cloud.gateway.websocket.proxy-ping")).isEqualTo(true);
        // === EXT:SCREEN_CFG:END ===
        // === EXT:SSO_SERVER_CFG:START ===
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains("/.well-known/*", "/oauth2/*");
        // === EXT:SSO_SERVER_CFG:END ===
        // === EXT:PAY_CFG:START ===
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains("/public/ext/pay/notify/**");
        // === EXT:PAY_CFG:END ===
        // === EXT:FILE_CFG:START ===
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains("/public/ext/file/share/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.crypto.exclude-paths"))
                .contains("/public/ext/file/share/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.sign.exclude-paths"))
                .contains("/public/ext/file/share/**");
        // === EXT:FILE_CFG:END ===
        // === EXT:DESKTOP_CFG:START ===
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains("/public/ext/desktop/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.crypto.exclude-paths"))
                .contains("/public/ext/desktop/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.sign.exclude-paths"))
                .contains("/public/ext/desktop/**");
        // === EXT:DESKTOP_CFG:END ===
        // === EXT:PORTAL_CFG:START ===
        assertThat(expectedExcludePaths).noneMatch(p -> p.contains("portal"));
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains("/portal/**")
                .noneMatch(p -> p.contains("/admin/ext/portal"));
        assertThat(readPropertyList(base, "ateng.cloud.gateway.crypto.exclude-paths"))
                .contains("/portal/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.sign.exclude-paths"))
                .contains("/portal/**");
        // === EXT:PORTAL_CFG:END ===
        // === EXT:JOB_CFG:START ===
        assertThat(expectedExcludePaths).noneMatch(p -> p.contains("/admin/ext/job"));
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .contains(
                        "/admin/ext/job/console/ateng-job",
                        "/admin/ext/job/console/ateng-job/",
                        "/admin/ext/job/console/ateng-job/index.html",
                        "/admin/ext/job/console/ateng-job/assets/**",
                        "/admin/ext/job/console/ateng-job/favicon.svg",
                        "/admin/ext/job/console/ateng-job/embed-sdk.js"
                )
                .noneMatch(p -> p.contains("/admin/ext/job/console/ateng-job/api"));
        assertThat(readPropertyList(base, "ateng.cloud.gateway.crypto.exclude-paths"))
                .contains("/admin/ext/job/console/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.sign.exclude-paths"))
                .contains("/admin/ext/job/console/**");
        // === EXT:JOB_CFG:END ===
        // === EXT:I18N_CFG:START ===
        assertThat(readPropertyList(base, "ateng.cloud.gateway.security.anonymous-only-paths"))
                .doesNotContain("/public/ext/i18n/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.crypto.exclude-paths"))
                .contains("/public/ext/i18n/**");
        assertThat(readPropertyList(base, "ateng.cloud.gateway.sign.exclude-paths"))
                .contains("/public/ext/i18n/**");
        // === EXT:I18N_CFG:END ===
        assertThat(base.getProperty("ateng.cloud.gateway.rate-limiter.enabled"))
                .isEqualTo("${SOLID_GATEWAY_RATE_LIMITER_ENABLED:true}");
        // === EXT:OPEN_PLATFORM_CFG:START ===
        assertThat(base.getProperty("ateng.cloud.gateway.rate-limiter.header-name"))
                .isEqualTo("X-App-Key");
        assertThat(base.getProperty("ateng.cloud.gateway.rate-limiter.header-fallback-to-ip"))
                .isEqualTo(true);
        // === EXT:OPEN_PLATFORM_CFG:END ===
        assertThat(base.getProperty("ateng.cloud.gateway.security.same-token-enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.cloud.gateway.security.sa-token-redis-dao-enabled")).isEqualTo(true);

        assertThat(base.getProperty("ateng.cloud.gateway.tenant.allow-header")).isEqualTo(false);
        // === EXT:MEMBER_CFG:START ===
        assertThat(base.getProperty("ateng.cloud.gateway.tenant.allow-header-paths[0]")).isEqualTo("/app/**");
        assertThat(base.getProperty("ateng.cloud.gateway.tenant.allow-header-paths[1]")).isNull();
        // === EXT:MEMBER_CFG:END ===
        assertThat(base.getProperty("ateng.cloud.gateway.tenant.allow-super-admin-switch")).isEqualTo(true);
        assertThat(base.getProperty("ateng.cloud.gateway.tenant.platform-tenant-ids[0]")).isEqualTo("0");
        assertThat(base.getProperty("ateng.cloud.gateway.tenant.super-admin-roles[0]")).isEqualTo("super_admin");
        assertThat(base.getProperty("ateng.cloud.gateway.tenant.super-admin-roles[1]")).isNull();

        assertThat(base.getProperty("ateng.cloud.gateway.endpoint.enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.cloud.gateway.endpoint.hyphenated-path")).isEqualTo(false);
        assertThat(base.getProperty("ateng.cloud.gateway.cors.allowed-custom-schemes"))
                .isEqualTo("${SOLID_CORS_ALLOWED_CUSTOM_SCHEMES:}");
        assertThat(base.getProperty("management.info.env.enabled")).isEqualTo(false);
        assertThat(base.getProperty("management.info.build.enabled")).isEqualTo(true);
        assertThat(base.getProperty("management.endpoint.health.group.liveness.include"))
                .isEqualTo("livenessState,ping");
        assertThat(base.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,redis");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[0]"))
                .isEqualTo("health");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[1]"))
                .isEqualTo("info");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[2]"))
                .isEqualTo("prometheus");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[3]")).isNull();
    }

    private static void assertDevYaml(PropertySource<?> dev) {
        assertThat(dev.getProperty("spring.config.import[0]"))
                .isEqualTo("optional:file:./ateng-solid-cloud/application-cloud-local.yml");
        assertThat(dev.getProperty("spring.config.import[1]"))
                .isEqualTo("optional:file:../application-cloud-local.yml");
        assertThat(dev.getProperty("spring.config.import[2]"))
                .isEqualTo("optional:classpath:application-local.yml");
        assertThat(dev.getProperty("spring.config.import[3]"))
                .isEqualTo("optional:nacos:ateng-solid-common.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(dev.getProperty("spring.config.import[4]"))
                .isEqualTo("optional:nacos:${spring.application.name}.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(dev.getProperty("spring.cloud.gateway.globalcors.add-to-simple-url-handler-mapping"))
                .isEqualTo(true);
        assertThat(dev.getProperty("spring.cloud.gateway.globalcors.cors-configurations[/**].allowed-origins[0]"))
                .isEqualTo("http://localhost:${SOLID_DEV_WEB_PORT:28000}");
        assertThat(dev.getProperty("spring.cloud.gateway.globalcors.cors-configurations[/**].allowed-origins[1]"))
                .isEqualTo("http://127.0.0.1:${SOLID_DEV_WEB_PORT:28000}");
        assertThat(dev.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("health,info,prometheus,atengGateway");
        assertThat(dev.getProperty("management.endpoint.health.show-details")).isEqualTo("always");
        assertThat(dev.getProperty("ateng.cloud.gateway.cors.allowed-custom-schemes"))
                .isEqualTo("${SOLID_CORS_ALLOWED_CUSTOM_SCHEMES:}");
    }

    private static void assertTestYaml(PropertySource<?> testYaml) {
        assertThat(testYaml.getProperty("spring.config.import")).isNull();
        assertThat(testYaml.getProperty("spring.cloud.nacos.discovery.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("spring.cloud.nacos.config.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.cloud.gateway.dynamic-route.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.cloud.gateway.security.sa-token-redis-dao-enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState");
    }

    private static void assertProdYaml(PropertySource<?> prod) {
        assertThat(prod.getProperty("spring.config.import[0]"))
                .isEqualTo("optional:nacos:ateng-solid-common.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(prod.getProperty("spring.config.import[1]"))
                .isEqualTo("optional:nacos:${spring.application.name}.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(prod.getProperty("spring.cloud.nacos.server-addr")).isEqualTo("${SOLID_NACOS_SERVER}");
        assertThat(prod.getProperty("spring.data.redis.host")).isEqualTo("${SOLID_REDIS_HOST}");
        assertThat(prod.getProperty("spring.data.redis.password")).isEqualTo("${SOLID_REDIS_PASSWORD}");
        assertThat(prod.getProperty("spring.datasource.url")).isNull();
        assertThat(prod.getProperty("ateng.boot.storage.s3.endpoint")).isNull();
        assertThat(prod.getProperty("ateng.solid.auth.session-handle-secret")).isNull();

        assertThat(prod.getProperty("spring.cloud.gateway.globalcors.add-to-simple-url-handler-mapping"))
                .isEqualTo("${SOLID_CORS_ENABLED:false}");
        assertThat(prod.getProperty("spring.cloud.gateway.globalcors.cors-configurations[/**].allowed-origins"))
                .isEqualTo("${SOLID_CORS_ALLOWED_ORIGINS:}");
        assertThat(prod.getProperty("management.server.port")).isEqualTo("${SOLID_GATEWAY_MANAGEMENT_PORT:29100}");
        assertThat(prod.getProperty("management.server.address")).isEqualTo("${SOLID_MANAGEMENT_ADDRESS:127.0.0.1}");
        assertThat(prod.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("${SOLID_ACTUATOR_EXPOSURE_INCLUDE:health,info,prometheus,atengGateway,nacosService}");
        assertThat(prod.getProperty("management.endpoint.health.show-details"))
                .isEqualTo("${SOLID_ACTUATOR_SHOW_DETAILS:never}");
        assertThat(prod.getProperty("ateng.boot.observability.security.stealth-mode")).isEqualTo(true);
        assertThat(prod.getProperty("ateng.cloud.nacos.network.fail-on-loopback"))
                .isEqualTo("${SOLID_NACOS_FAIL_ON_LOOPBACK:true}");
        assertThat(prod.getProperty("ateng.cloud.gateway.cors.allowed-custom-schemes"))
                .isEqualTo("${SOLID_CORS_ALLOWED_CUSTOM_SCHEMES:}");
    }

    private static void assertExampleYaml(PropertySource<?> example) {
        assertThat(example.getProperty("spring.cloud.nacos.server-addr"))
                .isEqualTo("${SOLID_NACOS_SERVER:127.0.0.1:8848}");
        assertThat(example.getProperty("spring.data.redis.host")).isEqualTo("${SOLID_REDIS_HOST:YOUR_REDIS_HOST}");
        assertThat(example.getProperty("spring.data.redis.password"))
                .isEqualTo("${SOLID_REDIS_PASSWORD:YOUR_REDIS_PASSWORD}");
        assertThat(example.getProperty("spring.datasource.url")).isNull();
    }

    private static List<String> readPropertyList(PropertySource<?> source, String prefix) {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            Object value = source.getProperty(prefix + "[" + i + "]");
            if (value == null) {
                break;
            }
            values.add(value.toString());
        }
        return values;
    }
}
