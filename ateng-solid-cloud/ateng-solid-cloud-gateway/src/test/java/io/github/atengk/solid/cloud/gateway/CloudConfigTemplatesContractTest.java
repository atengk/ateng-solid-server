package io.github.atengk.solid.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.cloud.gateway.properties.AtengGatewayDynamicRouteProperties;
import io.github.atengk.cloud.gateway.route.NacosRouteDefinitionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.filter.FilterDefinition;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 微服务配置模板契约测试，覆盖本地共享配置样例、Nacos 标准配置集、动态路由 JSON 与零密文安全扫描。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class CloudConfigTemplatesContractTest {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();
    private static final Pattern PLACEHOLDER_SECRET_PATTERN =
            Pattern.compile("^\\$\\{SOLID_[A-Z0-9_]+(?::(?:YOUR_[A-Z0-9_]+)?)?\\}$");
    private static final Pattern PRIVATE_IPV4_PATTERN =
            Pattern.compile("(?<![0-9.])(10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}|172\\.(?:1[6-9]|2\\d|3[01])\\.\\d{1,3}\\.\\d{1,3}|192\\.168\\.\\d{1,3}\\.\\d{1,3})(?![0-9.])");
    private static final Pattern DRIVE_PATH_PATTERN = Pattern.compile("(?<![A-Za-z])[A-Za-z]:[/\\\\]");
    private static final Set<String> NON_SECRET_TOKEN_KEYS = Set.of(
            "token-name", "token-style", "same-token-enabled",
            "sa-token-enabled", "sa-token-redis-dao-enabled", "sa-token-redis-timeout"
    );

    @Test
    @DisplayName("Slice 1: 本地三壳共享配置样例与 .gitignore 忽略规则应当完整对齐")
    void shouldProvideValidSharedCloudLocalExampleTemplateAndGitignoreRules() throws IOException {
        Path serverRoot = locateServerRoot();
        String gitignore = Files.readString(serverRoot.resolve(".gitignore"), StandardCharsets.UTF_8);
        assertThat(gitignore.lines().map(String::trim).toList()).contains(
                "**/application-cloud-local*.yml", "**/application-cloud-local*.yaml",
                "!**/application-cloud-local.example.yml", "!**/application-cloud-local.example.yaml"
        );

        Path examplePath = serverRoot.resolve("ateng-solid-cloud/application-cloud-local.example.yml");
        assertThat(Files.isRegularFile(examplePath)).isTrue();
        PropertySource<?> example = loadYaml(examplePath, "cloud-local-example");

        assertPropertiesMatch(example, Map.ofEntries(
                Map.entry("spring.cloud.nacos.server-addr", "${SOLID_NACOS_SERVER:127.0.0.1:8848}"),
                Map.entry("spring.cloud.nacos.namespace", "${SOLID_NACOS_NAMESPACE:}"),
                Map.entry("spring.cloud.nacos.username", "${SOLID_NACOS_USERNAME:}"),
                Map.entry("spring.cloud.nacos.password", "${SOLID_NACOS_PASSWORD:}"),
                Map.entry("spring.cloud.nacos.discovery.group", "${SOLID_NACOS_GROUP:DEFAULT_GROUP}"),
                Map.entry("spring.cloud.nacos.config.group", "${SOLID_NACOS_GROUP:DEFAULT_GROUP}"),
                Map.entry("spring.datasource.driver-class-name", "${SOLID_DB_DRIVER:}"),
                Map.entry("spring.datasource.username", "${SOLID_DB_USERNAME:YOUR_DB_USERNAME}"),
                Map.entry("spring.datasource.password", "${SOLID_DB_PASSWORD:YOUR_DB_PASSWORD}"),
                Map.entry("spring.data.redis.host", "${SOLID_REDIS_HOST:YOUR_REDIS_HOST}"),
                Map.entry("spring.data.redis.port", "${SOLID_REDIS_PORT:6379}"),
                Map.entry("spring.data.redis.password", "${SOLID_REDIS_PASSWORD:YOUR_REDIS_PASSWORD}"),
                Map.entry("spring.data.redis.database", "${SOLID_REDIS_DATABASE:0}"),
                Map.entry("spring.data.redis.lettuce.pool.enabled", true),
                Map.entry("ateng.boot.redis.key-prefix", "${SOLID_REDIS_KEY_PREFIX:solid:}"),
                Map.entry("spring.flyway.enabled", "${SOLID_FLYWAY_ENABLED:true}"),
                Map.entry("spring.flyway.table", "${SOLID_FLYWAY_TABLE:flyway_schema_history}"),
                Map.entry("ateng.cloud.nacos.network.fail-on-loopback", "${SOLID_NACOS_FAIL_ON_LOOPBACK:false}"),
                Map.entry("ateng.cloud.gateway.dynamic-route.enabled", "${SOLID_GATEWAY_DYNAMIC_ROUTE_ENABLED:true}"),
                Map.entry("ateng.boot.satoken.same-token.global-check", "${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}"),
                Map.entry("ateng.boot.mybatis-plus.tenant.enabled", "${SOLID_TENANT_ENABLED:false}"),
                Map.entry("ateng.boot.mybatis-plus.crypto.secret-key", "${SOLID_CRYPTO_SECRET_KEY:YOUR_CRYPTO_SECRET_KEY}"),
                Map.entry("ateng.solid.tenant.enabled", "${SOLID_TENANT_ENABLED:false}"),
                Map.entry("ateng.solid.auth.captcha-enabled", "${SOLID_AUTH_CAPTCHA_ENABLED:true}"),
                Map.entry("ateng.solid.auth.session-handle-secret", "${SOLID_AUTH_SESSION_HANDLE_SECRET:YOUR_SESSION_HANDLE_SECRET}"),
                Map.entry("ateng.boot.storage.type", "${SOLID_STORAGE_TYPE:s3}"),
                Map.entry("ateng.boot.storage.s3.endpoint", "${SOLID_S3_ENDPOINT:http://YOUR_S3_HOST:9000}"),
                Map.entry("ateng.boot.storage.s3.presign-endpoint", "${SOLID_S3_PRESIGN_ENDPOINT:}"),
                Map.entry("ateng.boot.storage.s3.bucket", "${SOLID_S3_BUCKET:YOUR_S3_BUCKET}"),
                Map.entry("ateng.boot.storage.s3.access-key", "${SOLID_S3_ACCESS_KEY:YOUR_S3_ACCESS_KEY}"),
                Map.entry("ateng.boot.storage.s3.secret-key", "${SOLID_S3_SECRET_KEY:YOUR_S3_SECRET_KEY}"),
                Map.entry("ateng.boot.storage.s3.path-style", "${SOLID_S3_PATH_STYLE:true}"),
                Map.entry("ateng.boot.storage.s3.auto-create-bucket", "${SOLID_S3_AUTO_CREATE_BUCKET:true}")
        ));
        assertThat(String.valueOf(example.getProperty("spring.datasource.url")))
                .startsWith("${SOLID_DB_URL:jdbc:mysql://YOUR_DB_HOST:3306/ateng_solid?");
        assertKeysNotNull(example,
                "spring.datasource.hikari.minimum-idle", "spring.datasource.hikari.maximum-pool-size",
                "spring.datasource.hikari.leak-detection-threshold", "spring.data.redis.lettuce.pool.max-active",
                "spring.data.redis.lettuce.pool.max-idle", "spring.data.redis.lettuce.pool.min-idle",
                "spring.data.redis.lettuce.pool.max-wait", "ateng.boot.redis.redisson.threads",
                "ateng.boot.redis.redisson.netty-threads", "ateng.boot.redis.redisson.connection-pool-size",
                "ateng.boot.redis.redisson.connection-minimum-idle-size");
    }

    @Test
    @DisplayName("Slice 2: Nacos gateway-routes.json 应当通过 NacosRouteDefinitionRepository 校验并与静态保底路由 1:1 对齐")
    void shouldParseAndValidateNacosGatewayRoutesJsonAgainstStaticRoutes() throws IOException {
        Path serverRoot = locateServerRoot();
        PropertySource<?> gatewayBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application.yml"),
                "gateway-base"
        );
        assertThat(gatewayBase.getProperty("ateng.cloud.gateway.dynamic-route.data-id")).isEqualTo("gateway-routes.json");

        Path routesJsonPath = serverRoot.resolve("deploy/nacos/gateway-routes.json");
        assertThat(Files.isRegularFile(routesJsonPath)).isTrue();
        NacosRouteDefinitionRepository repository = new NacosRouteDefinitionRepository(
                null, new AtengGatewayDynamicRouteProperties(), new ObjectMapper(), null);

        assertThat(repository.publishRoutes(Files.readString(routesJsonPath, StandardCharsets.UTF_8), false)).isTrue();
        assertThat(repository.isSnapshotHealthy()).isTrue();
        assertThat(repository.getLastRefreshError()).isNull();
        assertThat(repository.getRouteCount()).isGreaterThanOrEqualTo(3);

        Map<String, RouteDefinition> snapshot = repository.getRoutesSnapshot();
        for (int index = 0; index < 3; index++) {
            String staticId = String.valueOf(gatewayBase.getProperty("spring.cloud.gateway.routes[" + index + "].id"));
            String staticUri = String.valueOf(gatewayBase.getProperty("spring.cloud.gateway.routes[" + index + "].uri"));
            String staticPred = String.valueOf(
                    gatewayBase.getProperty("spring.cloud.gateway.routes[" + index + "].predicates[0]")
            );
            assertThat(staticPred).startsWith("Path=");
            assertThat(staticPred).doesNotContain("/admin/ext/**");

            RouteDefinition dynamicRoute = snapshot.get(staticId);
            assertThat(dynamicRoute).as("动态路由缺失静态保底路由: %s", staticId).isNotNull();
            assertThat(dynamicRoute.getUri()).isEqualTo(URI.create(staticUri));
            assertThat(dynamicRoute.getPredicates()).hasSize(1);
            assertThat(dynamicRoute.getPredicates().getFirst().getName()).isEqualTo("Path");
            assertThat(dynamicRoute.getPredicates().getFirst().getArgs())
                    .containsEntry("_genkey_0", staticPred.substring("Path=".length()));
            assertThat(dynamicRoute.getFilters()).extracting(FilterDefinition::getName).doesNotContain("StripPrefix");
        }
    }

    @Test
    @DisplayName("Slice 3.1: 三壳 dev/prod 导入链顺序与 test 离线物理绝缘应当与 Nacos 模板文件名 1:1 对齐")
    void shouldAlignThreeShellImportChainsAndOfflineTestIsolationWithNacosTemplates() throws IOException {
        Path serverRoot = locateServerRoot();
        Path nacosDir = serverRoot.resolve("deploy/nacos");
        assertThat(Files.isRegularFile(nacosDir.resolve("ateng-solid-common.yaml"))).isTrue();

        for (String shell : List.of("ateng-solid-cloud-gateway", "ateng-solid-cloud-auth", "ateng-solid-cloud-system")) {
            Path resDir = serverRoot.resolve("ateng-solid-cloud").resolve(shell).resolve("src/main/resources");
            PropertySource<?> base = loadYaml(resDir.resolve("application.yml"), shell + "-base");
            PropertySource<?> dev = loadYaml(resDir.resolve("application-dev.yml"), shell + "-dev");
            PropertySource<?> prod = loadYaml(resDir.resolve("application-prod.yml"), shell + "-prod");
            PropertySource<?> testYaml = loadYaml(resDir.resolve("application-test.yml"), shell + "-test");

            assertThat(base.getProperty("spring.config.import")).isNull();
            assertThat(testYaml.getProperty("spring.config.import")).isNull();
            assertPropertiesMatch(testYaml, Map.of(
                    "spring.cloud.nacos.discovery.enabled", false,
                    "spring.cloud.nacos.config.enabled", false,
                    "ateng.cloud.nacos.enabled", false
            ));
            assertListEquals(dev, "spring.config.import",
                    "optional:file:./ateng-solid-cloud/application-cloud-local.yml",
                    "optional:file:../application-cloud-local.yml",
                    "optional:classpath:application-local.yml",
                    "optional:nacos:ateng-solid-common.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}",
                    "optional:nacos:${spring.application.name}.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
            assertListEquals(prod, "spring.config.import",
                    "optional:nacos:ateng-solid-common.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}",
                    "optional:nacos:${spring.application.name}.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");

            String appName = String.valueOf(base.getProperty("spring.application.name"));
            assertThat(appName).isEqualTo(shell);
            assertThat(Files.isRegularFile(nacosDir.resolve(appName + ".yaml"))).isTrue();
        }
    }

    @Test
    @DisplayName("Slice 3.1b: Cloud 业务与认证基础 application.yml 应当暴露多租户与验证码环境变量占位符")
    void shouldExposeTenantAndCaptchaEnvPlaceholdersInCloudBaseConfigs() throws IOException {
        Path serverRoot = locateServerRoot();
        PropertySource<?> authBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-auth/src/main/resources/application.yml"),
                "cloud-auth-base"
        );
        assertThat(authBase.getProperty("ateng.solid.tenant.enabled")).isEqualTo("${SOLID_TENANT_ENABLED:false}");
        assertThat(authBase.getProperty("ateng.solid.auth.captcha-enabled"))
                .isEqualTo("${SOLID_AUTH_CAPTCHA_ENABLED:true}");
        assertThat(authBase.getProperty("ateng.solid.auth.desktop-session-timeout"))
                .isEqualTo("${SOLID_AUTH_DESKTOP_SESSION_TIMEOUT:7d}");
        assertThat(authBase.getProperty("ateng.solid.auth.desktop-session-active-timeout"))
                .isEqualTo("${SOLID_AUTH_DESKTOP_SESSION_ACTIVE_TIMEOUT:24h}");
        assertThat(resolveBooleanPlaceholder(authBase, "ateng.solid.tenant.enabled", "SOLID_TENANT_ENABLED", null))
                .isFalse();
        assertThat(resolveBooleanPlaceholder(authBase, "ateng.solid.tenant.enabled", "SOLID_TENANT_ENABLED", "true"))
                .isTrue();
        assertThat(resolveBooleanPlaceholder(
                authBase, "ateng.solid.auth.captcha-enabled", "SOLID_AUTH_CAPTCHA_ENABLED", null))
                .isTrue();
        assertThat(resolveBooleanPlaceholder(
                authBase, "ateng.solid.auth.captcha-enabled", "SOLID_AUTH_CAPTCHA_ENABLED", "false"))
                .isFalse();

        PropertySource<?> systemBase = loadYaml(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application.yml"),
                "cloud-system-base"
        );
        assertThat(systemBase.getProperty("ateng.boot.mybatis-plus.tenant.enabled"))
                .isEqualTo("${SOLID_TENANT_ENABLED:false}");
        assertThat(systemBase.getProperty("ateng.solid.tenant.enabled"))
                .isEqualTo("${SOLID_TENANT_ENABLED:false}");
        assertThat(resolveBooleanPlaceholder(
                systemBase, "ateng.boot.mybatis-plus.tenant.enabled", "SOLID_TENANT_ENABLED", null))
                .isFalse();
        assertThat(resolveBooleanPlaceholder(
                systemBase, "ateng.boot.mybatis-plus.tenant.enabled", "SOLID_TENANT_ENABLED", "true"))
                .isTrue();
        assertThat(resolveBooleanPlaceholder(systemBase, "ateng.solid.tenant.enabled", "SOLID_TENANT_ENABLED", null))
                .isFalse();
        assertThat(resolveBooleanPlaceholder(systemBase, "ateng.solid.tenant.enabled", "SOLID_TENANT_ENABLED", "true"))
                .isTrue();
    }

    private static boolean resolveBooleanPlaceholder(
            PropertySource<?> baseSource,
            String propertyKey,
            String envKey,
            String envOverride
    ) {
        MockEnvironment mockEnv = new MockEnvironment();
        if (envOverride != null) {
            mockEnv.setProperty(envKey, envOverride);
        }
        mockEnv.getPropertySources().addLast(baseSource);
        return Boolean.TRUE.equals(mockEnv.getProperty(propertyKey, Boolean.class));
    }

    @Test
    @DisplayName("Slice 3.2: 四份 Nacos YAML 配置集模板应当与 #81-#83 三壳运行契约 100% 对齐且零跨壳污染")
    void shouldAlignFourNacosYamlTemplatesWithThreeShellContracts() throws IOException {
        Path nacosDir = locateServerRoot().resolve("deploy/nacos");
        assertCommonNacosTemplate(loadYaml(nacosDir.resolve("ateng-solid-common.yaml"), "nacos-common"));
        assertGatewayNacosTemplate(loadYaml(nacosDir.resolve("ateng-solid-cloud-gateway.yaml"), "nacos-gateway"));
        assertAuthNacosTemplate(loadYaml(nacosDir.resolve("ateng-solid-cloud-auth.yaml"), "nacos-auth"));
        assertSystemNacosTemplate(loadYaml(nacosDir.resolve("ateng-solid-cloud-system.yaml"), "nacos-system"));
    }

    @Test
    @DisplayName("Slice 4: 全部 9 份配置模板应当零明文凭据、零私网地址、零盘符绝对路径且源码零 @RefreshScope")
    void shouldContainZeroPlaintextSecretsPrivateIpsAbsolutePathsOrRefreshScope() throws IOException {
        Path serverRoot = locateServerRoot();
        List<Path> templateFiles = List.of(
                serverRoot.resolve("ateng-solid-cloud/application-cloud-local.example.yml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-common.yaml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-gateway.yaml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-auth.yaml"),
                serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml"),
                serverRoot.resolve("deploy/nacos/gateway-routes.json"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-gateway/src/main/resources/application-local.example.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-auth/src/main/resources/application-local.example.yml"),
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application-local.example.yml")
        );

        for (Path file : templateFiles) {
            assertThat(Files.isRegularFile(file)).as("模板文件缺失: %s", file).isTrue();
            String content = Files.readString(file, StandardCharsets.UTF_8);
            assertThat(PRIVATE_IPV4_PATTERN.matcher(content).find())
                    .as("模板严禁包含私有内网 IPv4: %s", file).isFalse();
            assertThat(DRIVE_PATH_PATTERN.matcher(content).find())
                    .as("模板严禁包含本地盘符路径: %s", file).isFalse();
            assertThat(content).as("模板严禁包含 file:/// 绝对路径: %s", file).doesNotContain("file:///");

            if (!file.getFileName().toString().endsWith(".json")) {
                PropertySource<?> ps = loadYaml(file, file.getFileName().toString());
                assertThat(ps).isInstanceOf(EnumerablePropertySource.class);
                for (String key : ((EnumerablePropertySource<?>) ps).getPropertyNames()) {
                    if (isSensitiveSecretKey(key)) {
                        String val = String.valueOf(ps.getProperty(key));
                        assertThat(val)
                                .as("敏感配置 %s.%s 必须采用 ${SOLID_*} 或 YOUR_* 大写占位符", file.getFileName(), key)
                                .matches(PLACEHOLDER_SECRET_PATTERN);
                    }
                }
            }
        }

        try (Stream<Path> walk = Files.walk(serverRoot.resolve("ateng-solid-cloud"))) {
            List<Path> javaFiles = walk.filter(p -> p.toString().endsWith(".java")
                    && p.toString().replace('\\', '/').contains("/src/main/java/")).toList();
            assertThat(javaFiles).isNotEmpty();
            for (Path javaFile : javaFiles) {
                assertThat(Files.readString(javaFile, StandardCharsets.UTF_8))
                        .as("源码禁止出现 @RefreshScope: %s", javaFile)
                        .doesNotContain("@RefreshScope");
            }
        }
    }

    private static boolean isSensitiveSecretKey(String key) {
        String leaf = key.contains(".") ? key.substring(key.lastIndexOf('.') + 1) : key;
        if (NON_SECRET_TOKEN_KEYS.contains(leaf)) {
            return false;
        }
        return leaf.equals("password") || leaf.endsWith("-password")
                || leaf.equals("secret") || leaf.endsWith("-secret")
                || leaf.equals("secret-key") || leaf.endsWith("-secret-key")
                || leaf.equals("access-key") || leaf.endsWith("-access-key")
                || leaf.equals("token") || leaf.endsWith("-token");
    }

    private static void assertCommonNacosTemplate(PropertySource<?> common) {
        assertPropertiesMatch(common, Map.ofEntries(
                Map.entry("spring.data.redis.host", "${SOLID_REDIS_HOST}"),
                Map.entry("spring.data.redis.port", "${SOLID_REDIS_PORT:6379}"),
                Map.entry("spring.data.redis.password", "${SOLID_REDIS_PASSWORD}"),
                Map.entry("spring.data.redis.database", "${SOLID_REDIS_DATABASE:0}"),
                Map.entry("spring.data.redis.lettuce.pool.enabled", true),
                Map.entry("ateng.boot.redis.key-prefix", "${SOLID_REDIS_KEY_PREFIX:solid:}"),
                Map.entry("dubbo.application.qos-enable", false),
                Map.entry("dubbo.application.register-mode", "interface"),
                Map.entry("dubbo.registry.group", "${SOLID_NACOS_GROUP:DEFAULT_GROUP}"),
                Map.entry("dubbo.registry.register-mode", "interface"),
                Map.entry("dubbo.registry.use-as-config-center", false),
                Map.entry("dubbo.registry.use-as-metadata-center", false),
                Map.entry("dubbo.consumer.group", "${SOLID_DUBBO_GROUP:ateng-solid}"),
                Map.entry("dubbo.consumer.version", "${SOLID_DUBBO_VERSION:1.0.0}"),
                Map.entry("dubbo.provider.group", "${SOLID_DUBBO_GROUP:ateng-solid}"),
                Map.entry("dubbo.provider.version", "${SOLID_DUBBO_VERSION:1.0.0}"),
                Map.entry("ateng.cloud.nacos.drain-timeout", "5s"),
                Map.entry("ateng.cloud.nacos.metadata.startup-time", true),
                Map.entry("ateng.cloud.nacos.metadata.warmup-duration", "60s"),
                Map.entry("ateng.cloud.nacos.network.fail-on-loopback", "${SOLID_NACOS_FAIL_ON_LOOPBACK:true}"),
                Map.entry("ateng.cloud.nacos.config.enforce-bean-immutability", true),
                Map.entry("ateng.cloud.dubbo.retries", 0),
                Map.entry("ateng.cloud.dubbo.timeout", "5000ms"),
                Map.entry("ateng.cloud.dubbo.application.shut-wait", "10s"),
                Map.entry("ateng.cloud.dubbo.exception.translate-consumer-rpc-exception", true),
                Map.entry("ateng.cloud.dubbo.same-token.enabled", true),
                Map.entry("management.endpoint.health.probes.enabled", true),
                Map.entry("management.endpoint.health.show-details", "${SOLID_ACTUATOR_SHOW_DETAILS:never}"),
                Map.entry("management.endpoint.health.group.liveness.include", "livenessState,ping"),
                Map.entry("management.health.db.enabled", false),
                Map.entry("management.info.env.enabled", false),
                Map.entry("management.info.build.enabled", true),
                Map.entry("ateng.boot.observability.health.cache-ttl", "15s"),
                Map.entry("ateng.boot.observability.security.stealth-mode", true)
        ));
        assertThat(common.getProperty("ateng.boot.redis.redisson.connection-pool-size")).isNotNull();
        assertListEquals(common, "ateng.boot.observability.security.whitelisted-endpoints",
                "health", "info", "prometheus");
        assertForbiddenPrefixes(common, "spring.datasource.", "ateng.boot.web.", "ateng.boot.satoken.");
    }

    private static void assertGatewayNacosTemplate(PropertySource<?> gw) {
        assertPropertiesMatch(gw, Map.ofEntries(
                Map.entry("server.port", "${SOLID_GATEWAY_PORT:28100}"),
                Map.entry("spring.lifecycle.timeout-per-shutdown-phase", "20s"),
                Map.entry("spring.cloud.gateway.globalcors.add-to-simple-url-handler-mapping", "${SOLID_CORS_ENABLED:false}"),
                Map.entry("spring.cloud.gateway.globalcors.cors-configurations[/**].allowed-origins",
                        "${SOLID_CORS_ALLOWED_ORIGINS:}"),
                Map.entry("spring.cloud.gateway.globalcors.cors-configurations[/**].allow-credentials",
                        "${SOLID_CORS_ALLOW_CREDENTIALS:false}"),
                Map.entry("sa-token.token-name", "satoken"),
                Map.entry("sa-token.active-timeout", "${SOLID_GATEWAY_SATOKEN_ACTIVE_TIMEOUT_SECONDS:1800}"),
                Map.entry("sa-token.dynamic-active-timeout", true),
                Map.entry("ateng.cloud.gateway.dynamic-route.enabled", "${SOLID_GATEWAY_DYNAMIC_ROUTE_ENABLED:true}"),
                Map.entry("ateng.cloud.gateway.dynamic-route.data-id", "gateway-routes.json"),
                Map.entry("ateng.cloud.gateway.dynamic-route.group", "${SOLID_NACOS_GROUP:DEFAULT_GROUP}"),
                Map.entry("ateng.cloud.gateway.dynamic-route.timeout", "5s"),
                Map.entry("ateng.cloud.gateway.rate-limiter.enabled", "${SOLID_GATEWAY_RATE_LIMITER_ENABLED:true}"),
                // === EXT:OPEN_PLATFORM_CFG:START ===
                Map.entry("ateng.cloud.gateway.rate-limiter.header-name", "X-App-Key"),
                Map.entry("ateng.cloud.gateway.rate-limiter.header-fallback-to-ip", true),
                // === EXT:OPEN_PLATFORM_CFG:END ===
                // === EXT:SCREEN_CFG:START ===
                Map.entry("ateng.cloud.gateway.websocket.max-frame-payload-length", "512KB"),
                Map.entry("ateng.cloud.gateway.websocket.proxy-ping", true),
                Map.entry("ateng.cloud.gateway.security.ws-ticket.enabled", false),
                // === EXT:SCREEN_CFG:END ===
                Map.entry("ateng.cloud.gateway.endpoint.enabled", true),
                Map.entry("ateng.cloud.gateway.endpoint.hyphenated-path", false),
                Map.entry("ateng.cloud.gateway.openapi.enabled", false),
                Map.entry("ateng.cloud.gateway.openapi.guard-mode", "DISABLED"),
                Map.entry("ateng.cloud.gateway.cors.allowed-custom-schemes", "${SOLID_CORS_ALLOWED_CUSTOM_SCHEMES:}"),
                Map.entry("ateng.cloud.gateway.security.trusted-proxy-count", "${SOLID_GATEWAY_TRUSTED_PROXY_COUNT:1}"),
                Map.entry("ateng.cloud.gateway.security.default-login-type", "admin"),
                Map.entry("ateng.cloud.gateway.security.same-token-enabled", true),
                Map.entry("ateng.cloud.gateway.security.sa-token-redis-dao-enabled", true),
                Map.entry("ateng.cloud.gateway.tenant.allow-header", false),
                Map.entry("ateng.cloud.gateway.tenant.allow-super-admin-switch", true),
                Map.entry("management.server.port", "${SOLID_GATEWAY_MANAGEMENT_PORT:29100}"),
                Map.entry("management.endpoint.health.group.readiness.include", "readinessState,redis")
        ));
        assertThat(String.valueOf(gw.getProperty("spring.cloud.gateway.default-filters[0]")))
                .contains("DedupeResponseHeader");
        assertListEquals(gw, "spring.cloud.gateway.globalcors.cors-configurations[/**].exposed-headers",
                "X-Trace-Id", "Content-Disposition");
        assertListEquals(gw, "ateng.cloud.gateway.security.login-type-mappings.admin", "/admin/**");
        // === EXT:MEMBER_CFG:START ===
        assertListEquals(gw, "ateng.cloud.gateway.security.login-type-mappings.app", "/app/**");
        // === EXT:MEMBER_CFG:END ===
        assertListEquals(gw, "ateng.cloud.gateway.security.exclude-paths",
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
        // === EXT:OPEN_PLATFORM_CFG:START ===
        // === EXT:SCREEN_CFG:START ===
        // === EXT:SSO_SERVER_CFG:START ===
        // === EXT:PAY_CFG:START ===
        // === EXT:FILE_CFG:START ===
        // === EXT:DESKTOP_CFG:START ===
        // === EXT:PORTAL_CFG:START ===
        // === EXT:JOB_CFG:START ===
        assertListEquals(gw, "ateng.cloud.gateway.security.anonymous-only-paths",
                "/open/**",
                "/admin/ext/screen/ws",
                "/public/ext/screen/**",
                "/.well-known/*",
                "/oauth2/*",
                "/public/ext/pay/notify/**",
                "/public/ext/file/share/**",
                "/public/ext/desktop/**",
                "/portal/**",
                "/admin/ext/job/console/ateng-job",
                "/admin/ext/job/console/ateng-job/",
                "/admin/ext/job/console/ateng-job/index.html",
                "/admin/ext/job/console/ateng-job/assets/**",
                "/admin/ext/job/console/ateng-job/favicon.svg",
                "/admin/ext/job/console/ateng-job/embed-sdk.js");
        // === EXT:JOB_CFG:END ===
        // === EXT:PORTAL_CFG:END ===
        // === EXT:DESKTOP_CFG:END ===
        // === EXT:FILE_CFG:END ===
        // === EXT:PAY_CFG:END ===
        // === EXT:SSO_SERVER_CFG:END ===
        // === EXT:SCREEN_CFG:END ===
        // === EXT:OPEN_PLATFORM_CFG:END ===
        assertListEquals(gw, "ateng.cloud.gateway.tenant.platform-tenant-ids", "0");
        // === EXT:MEMBER_CFG:START ===
        assertListEquals(gw, "ateng.cloud.gateway.tenant.allow-header-paths", "/app/**");
        // === EXT:MEMBER_CFG:END ===
        assertListEquals(gw, "ateng.cloud.gateway.tenant.super-admin-roles", "super_admin");
        assertForbiddenPrefixes(gw, "spring.datasource.", "ateng.boot.web.", "ateng.boot.satoken.");
    }

    private static void assertAuthNacosTemplate(PropertySource<?> auth) {
        assertPropertiesMatch(auth, Map.ofEntries(
                Map.entry("server.port", "${SOLID_AUTH_PORT:28101}"),
                Map.entry("spring.lifecycle.timeout-per-shutdown-phase", "25s"),
                Map.entry("dubbo.application.qos-enable", false),
                Map.entry("dubbo.application.register-mode", "interface"),
                Map.entry("ateng.boot.web.cors.enabled", false),
                Map.entry("ateng.boot.web.shutdown.drain-timeout", "5s"),
                Map.entry("ateng.boot.async.await-termination", "15s"),
                Map.entry("ateng.boot.satoken.primary-login-type", "admin"),
                Map.entry("ateng.boot.satoken.token.timeout", "24h"),
                Map.entry("ateng.boot.satoken.token.active-timeout", "${SOLID_SATOKEN_ACTIVE_TIMEOUT:30m}"),
                Map.entry("sa-token.dynamic-active-timeout", true),
                Map.entry("ateng.boot.satoken.same-token.enabled", true),
                Map.entry("ateng.boot.satoken.same-token.global-check", "${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}"),
                Map.entry("ateng.boot.satoken.login-defense.enabled", true),
                // === EXT:MEMBER_CFG:START ===
                Map.entry("ateng.solid.ext.member.enabled", "${SOLID_EXT_MEMBER_ENABLED:false}"),
                Map.entry("ateng.solid.ext.member.mock-login-enabled", "${SOLID_EXT_MEMBER_MOCK_LOGIN_ENABLED:false}"),
                Map.entry("ateng.solid.ext.member.allow-mock-in-prod", "${SOLID_EXT_MEMBER_ALLOW_MOCK_IN_PROD:false}"),
                Map.entry("ateng.solid.ext.member.token-timeout", "7d"),
                Map.entry("ateng.solid.ext.member.active-timeout", "-1s"),
                // === EXT:MEMBER_CFG:END ===
                Map.entry("ateng.solid.tenant.enabled", "${SOLID_TENANT_ENABLED:false}"),
                Map.entry("ateng.solid.auth.captcha-enabled", "${SOLID_AUTH_CAPTCHA_ENABLED:true}"),
                Map.entry("ateng.solid.auth.session-handle-secret", "${SOLID_AUTH_SESSION_HANDLE_SECRET}"),
                Map.entry("ateng.solid.auth.desktop-session-timeout", "${SOLID_AUTH_DESKTOP_SESSION_TIMEOUT:7d}"),
                Map.entry("ateng.solid.auth.desktop-session-active-timeout",
                        "${SOLID_AUTH_DESKTOP_SESSION_ACTIVE_TIMEOUT:24h}"),
                Map.entry("ateng.solid.cloud.dubbo.consumer-enabled", true),
                Map.entry("management.server.port", "${SOLID_AUTH_MANAGEMENT_PORT:29101}"),
                Map.entry("management.endpoint.health.group.readiness.include", "readinessState,redis")
        ));
        assertListEquals(auth, "ateng.boot.satoken.super-admin-roles", "super_admin");
        // === EXT:MEMBER_CFG:START ===
        assertListEquals(auth, "ateng.boot.satoken.tenant.allow-anonymous-header-paths", "/app/**");
        assertListEquals(auth, "ateng.boot.satoken.interceptor.login-type-routes.app", "/app/**");
        // === EXT:MEMBER_CFG:END ===
        List<String> authExcludeParams = new ArrayList<>();
        for (int i = 0; i < 128; i++) {
            Object val = auth.getProperty("ateng.boot.web.operate-log.default-exclude-params[" + i + "]");
            if (val == null) {
                break;
            }
            authExcludeParams.add(val.toString());
        }
        assertThat(authExcludeParams)
                .contains("clientSecret", "client_secret", "secondarySecret", "privateKeyPem",
                        "code", "codeVerifier", "code_verifier", "idToken", "id_token",
                        "idTokenHint", "id_token_hint", "rawSecret", "refreshToken",
                        "refresh_token", "accessToken", "access_token",
                        "jsCode", "phoneCode", "sessionKey", "secretConfigJson",
                        "identityToken", "authorizationCode", "applePrivateKeyPem", "revokeToken", "extractCode",
                        "deviceSecret", "signature",
                        "captchaCode", "websiteTrap", "previewToken");
        assertForbiddenPrefixes(auth, "spring.datasource.", "ateng.boot.mybatis-plus.", "ateng.boot.storage.");
    }

    private static void assertSystemNacosTemplate(PropertySource<?> system) {
        assertPropertiesMatch(system, Map.ofEntries(
                Map.entry("server.port", "${SOLID_SYSTEM_PORT:28102}"),
                Map.entry("spring.lifecycle.timeout-per-shutdown-phase", "25s"),
                Map.entry("spring.datasource.url", "${SOLID_DB_URL}"),
                Map.entry("spring.datasource.username", "${SOLID_DB_USERNAME}"),
                Map.entry("spring.datasource.password", "${SOLID_DB_PASSWORD}"),
                Map.entry("spring.flyway.enabled", "${SOLID_FLYWAY_ENABLED:false}"),
                Map.entry("spring.flyway.table", "${SOLID_FLYWAY_TABLE:flyway_schema_history}"),
                Map.entry("dubbo.application.qos-enable", false),
                Map.entry("dubbo.application.register-mode", "interface"),
                Map.entry("dubbo.application.protocol", "tri"),
                Map.entry("dubbo.protocol.name", "tri"),
                Map.entry("dubbo.protocol.port", "${SOLID_DUBBO_PORT:30102}"),
                Map.entry("dubbo.protocol.serialization", "fastjson2"),
                Map.entry("ateng.cloud.dubbo.same-token.enabled", true),
                Map.entry("ateng.cloud.dubbo.same-token.check", true),
                Map.entry("ateng.boot.web.cors.enabled", false),
                Map.entry("ateng.boot.web.enum.endpoint-enabled", false),
                Map.entry("ateng.boot.web.shutdown.drain-timeout", "5s"),
                Map.entry("ateng.boot.satoken.same-token.enabled", true),
                Map.entry("ateng.boot.satoken.same-token.global-check", "${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}"),
                Map.entry("sa-token.dynamic-active-timeout", true),
                Map.entry("ateng.boot.mybatis-plus.data-permission.failure-strategy", "DENY_ALL"),
                Map.entry("ateng.boot.mybatis-plus.tenant.enabled", "${SOLID_TENANT_ENABLED:false}"),
                Map.entry("ateng.boot.mybatis-plus.crypto.secret-key", "${SOLID_CRYPTO_SECRET_KEY}"),
                Map.entry("ateng.boot.storage.type", "${SOLID_STORAGE_TYPE:s3}"),
                Map.entry("ateng.boot.storage.s3.endpoint", "${SOLID_S3_ENDPOINT}"),
                Map.entry("ateng.boot.storage.s3.presign-endpoint", "${SOLID_S3_PRESIGN_ENDPOINT:}"),
                Map.entry("ateng.boot.storage.s3.bucket", "${SOLID_S3_BUCKET}"),
                Map.entry("ateng.boot.storage.s3.access-key", "${SOLID_S3_ACCESS_KEY}"),
                Map.entry("ateng.boot.storage.s3.secret-key", "${SOLID_S3_SECRET_KEY}"),
                Map.entry("ateng.boot.storage.s3.region", "${SOLID_S3_REGION:us-east-1}"),
                Map.entry("ateng.boot.storage.s3.domain", "${SOLID_S3_DOMAIN:}"),
                Map.entry("ateng.boot.storage.local.base-path", "${SOLID_STORAGE_LOCAL_PATH:/opt/app/data/storage}"),
                Map.entry("ateng.boot.storage.local.domain", "${SOLID_STORAGE_LOCAL_DOMAIN:}"),
                Map.entry("ateng.boot.storage.local.secret-key", "${SOLID_STORAGE_LOCAL_SECRET:}"),
                Map.entry("ateng.boot.storage.local.download-endpoint-enabled", true),
                Map.entry("ateng.boot.storage.local.upload-endpoint-enabled", false),
                Map.entry("ateng.boot.storage.guard.enabled", true),
                Map.entry("ateng.boot.storage.guard.strict-magic-check", true),
                Map.entry("ateng.boot.storage.guard.max-file-size", "500MB"),
                Map.entry("ateng.solid.tenant.enabled", "${SOLID_TENANT_ENABLED:false}"),
                Map.entry("ateng.solid.init.enabled", "${SOLID_INIT_ENABLED:true}"),
                Map.entry("ateng.solid.init.super-admin-username", "superadmin"),
                Map.entry("ateng.solid.init.super-admin-password", "${SOLID_INIT_SUPER_ADMIN_PASSWORD:}"),
                Map.entry("ateng.solid.data-scope.max-dept-in-size", 1000),
                Map.entry("ateng.solid.user.import-max-rows", 500),
                Map.entry("ateng.solid.cache.dict-ttl", "30m"),
                Map.entry("ateng.solid.cache.config-ttl", "30m"),
                // === EXT:OPEN_PLATFORM_CFG:START ===
                Map.entry("ateng.boot.webhook.enabled", "${SOLID_EXT_OPEN_PLATFORM_ENABLED:${ateng.solid.ext.open-platform.enabled:false}}"),
                Map.entry("ateng.solid.ext.open-platform.enabled", "${SOLID_EXT_OPEN_PLATFORM_ENABLED:false}"),
                // === EXT:OPEN_PLATFORM_CFG:END ===
                // === EXT:SCREEN_CFG:START ===
                Map.entry("ateng.solid.ext.screen.enabled", "${SOLID_EXT_SCREEN_ENABLED:false}"),
                Map.entry("ateng.solid.ext.screen.realtime-enabled", "${SOLID_EXT_SCREEN_REALTIME_ENABLED:false}"),
                Map.entry("ateng.solid.ext.screen.demo-metrics-enabled", "${SOLID_EXT_SCREEN_DEMO_METRICS_ENABLED:false}"),
                // === EXT:SCREEN_CFG:END ===
                // === EXT:MESSAGE_CFG:START ===
                Map.entry("ateng.solid.ext.message.enabled", "${SOLID_EXT_MESSAGE_ENABLED:false}"),
                Map.entry("ateng.solid.ext.message.allow-platform-fallback", "${SOLID_EXT_MESSAGE_ALLOW_PLATFORM_FALLBACK:false}"),
                Map.entry("ateng.solid.ext.message.allow-private-webhook-in-non-prod", false),
                // === EXT:MESSAGE_CFG:END ===
                // === EXT:TASK_CENTER_CFG:START ===
                Map.entry("ateng.solid.ext.task-center.enabled", "${SOLID_EXT_TASK_CENTER_ENABLED:false}"),
                Map.entry("ateng.solid.ext.task-center.upload-mode", "${SOLID_EXT_TASK_CENTER_UPLOAD_MODE:AUTO}"),
                // === EXT:TASK_CENTER_CFG:END ===
                // === EXT:AUDIT_DIFF_CFG:START ===
                Map.entry("ateng.solid.ext.audit-diff.enabled", "${SOLID_EXT_AUDIT_DIFF_ENABLED:false}"),
                Map.entry("ateng.solid.ext.audit-diff.retention-days", "${SOLID_EXT_AUDIT_DIFF_RETENTION_DAYS:180}"),
                // === EXT:AUDIT_DIFF_CFG:END ===
                // === EXT:PAY_CFG:START ===
                Map.entry("ateng.solid.ext.pay.enabled", "${SOLID_EXT_PAY_ENABLED:false}"),
                Map.entry("ateng.solid.ext.pay.allow-mock-in-prod", "${SOLID_EXT_PAY_ALLOW_MOCK_IN_PROD:false}"),
                Map.entry("ateng.solid.ext.pay.public-notify-base-url", "${SOLID_EXT_PAY_PUBLIC_NOTIFY_BASE_URL:https://pay-notify.example.com}"),
                // === EXT:PAY_CFG:END ===
                // === EXT:DOCUMENT_CFG:START ===
                Map.entry("ateng.solid.ext.document.enabled", "${SOLID_EXT_DOCUMENT_ENABLED:false}"),
                Map.entry("ateng.solid.ext.document.upload-mode", "${SOLID_EXT_DOCUMENT_UPLOAD_MODE:AUTO}"),
                Map.entry("ateng.solid.ext.document.gotenberg.enabled", "${SOLID_DOCUMENT_GOTENBERG_ENABLED:false}"),
                // === EXT:DOCUMENT_CFG:END ===
                // === EXT:AI_CFG:START ===
                Map.entry("ateng.solid.ext.ai.enabled", "${SOLID_EXT_AI_ENABLED:false}"),
                Map.entry("ateng.solid.ext.ai.vector-store.mode", "${SOLID_EXT_AI_VECTOR_MODE:db}"),
                Map.entry("ateng.solid.ext.ai.upload.mode", "${SOLID_EXT_AI_UPLOAD_MODE:AUTO}"),
                Map.entry("ateng.solid.ext.ai.chat.stream-timeout-seconds", 300),
                Map.entry("ateng.solid.ext.ai.audit.cleanup-cron", "0 0 4 * * ?"),
                // === EXT:AI_CFG:END ===
                // === EXT:MEMBER_CFG:START ===
                Map.entry("ateng.solid.ext.member.enabled", "${SOLID_EXT_MEMBER_ENABLED:false}"),
                Map.entry("ateng.solid.ext.member.mock-login-enabled", "${SOLID_EXT_MEMBER_MOCK_LOGIN_ENABLED:false}"),
                Map.entry("ateng.solid.ext.member.allow-mock-in-prod", "${SOLID_EXT_MEMBER_ALLOW_MOCK_IN_PROD:false}"),
                Map.entry("ateng.solid.ext.member.token-timeout", "7d"),
                Map.entry("ateng.solid.ext.member.active-timeout", "-1s"),
                // === EXT:MEMBER_CFG:END ===
                // === EXT:DESKTOP_CFG:START ===
                Map.entry("ateng.solid.ext.desktop.enabled", "${SOLID_EXT_DESKTOP_ENABLED:false}"),
                Map.entry("ateng.solid.ext.desktop.allow-http-download-url",
                        "${SOLID_EXT_DESKTOP_ALLOW_HTTP_DOWNLOAD_URL:false}"),
                Map.entry("ateng.solid.ext.desktop.proof-max-skew", "300s"),
                Map.entry("ateng.solid.ext.desktop.proof-nonce-ttl", "10m"),
                // === EXT:DESKTOP_CFG:END ===
                // === EXT:WORKSPACE_CFG:START ===
                Map.entry("ateng.solid.ext.workspace.enabled", "${SOLID_EXT_WORKSPACE_ENABLED:false}"),
                Map.entry("ateng.solid.ext.workspace.max-push-batch-size", 100),
                Map.entry("ateng.solid.ext.workspace.default-pull-limit", 100),
                Map.entry("ateng.solid.ext.workspace.max-pull-limit", 200),
                Map.entry("ateng.solid.ext.workspace.search-provider-timeout", "1500ms"),
                // === EXT:WORKSPACE_CFG:END ===
                // === EXT:PORTAL_CFG:START ===
                Map.entry("ateng.solid.ext.portal.enabled", "${SOLID_EXT_PORTAL_ENABLED:false}"),
                Map.entry("ateng.solid.ext.portal.allow-site-code-fallback",
                        "${SOLID_EXT_PORTAL_ALLOW_SITE_CODE_FALLBACK:false}"),
                Map.entry("ateng.solid.ext.portal.allow-local-test-domains",
                        "${SOLID_EXT_PORTAL_ALLOW_LOCAL_TEST_DOMAINS:false}"),
                Map.entry("ateng.solid.ext.portal.public-base-url", "${SOLID_EXT_PORTAL_PUBLIC_BASE_URL:}"),
                Map.entry("ateng.solid.ext.portal.lead.enabled", "${SOLID_EXT_PORTAL_LEAD_ENABLED:true}"),
                Map.entry("ateng.solid.ext.portal.lead.captcha-enabled",
                        "${SOLID_EXT_PORTAL_LEAD_CAPTCHA_ENABLED:true}"),
                // === EXT:PORTAL_CFG:END ===
                // === EXT:JOB_CFG:START ===
                Map.entry("ateng.solid.ext.job.enabled", "${SOLID_EXT_JOB_ENABLED:false}"),
                Map.entry("ateng.solid.ext.job.mode", "${SOLID_EXT_JOB_MODE:embedded}"),
                Map.entry("ateng.solid.ext.job.scheduler-enabled", "${SOLID_EXT_JOB_SCHEDULER_ENABLED:true}"),
                Map.entry("ateng.solid.ext.job.worker-group", "${SOLID_EXT_JOB_WORKER_GROUP:solid-server}"),
                Map.entry("ateng.solid.ext.job.worker-auth-mode", "${SOLID_EXT_JOB_WORKER_AUTH_MODE:HMAC_SHA256}"),
                Map.entry("ateng.solid.ext.job.demo-handlers-enabled", "${SOLID_EXT_JOB_DEMO_HANDLERS_ENABLED:false}"),
                // === EXT:JOB_CFG:END ===
                Map.entry("management.server.port", "${SOLID_SYSTEM_MANAGEMENT_PORT:29102}"),
                Map.entry("management.endpoint.health.group.readiness.include", "readinessState,dynamicDatasource,redis")
        ));
        assertThat(system.getProperty("spring.datasource.driver-class-name")).isEqualTo("${SOLID_DB_DRIVER:}");
        assertListEquals(system, "spring.flyway.locations",
                "classpath:db/migration/system/{vendor}");
        assertListEquals(system, "ateng.boot.satoken.super-admin-roles", "super_admin");
        // === EXT:MEMBER_CFG:START ===
        assertListEquals(system, "ateng.boot.satoken.tenant.allow-anonymous-header-paths", "/app/**");
        assertListEquals(system, "ateng.boot.satoken.interceptor.login-type-routes.app", "/app/**");
        // === EXT:MEMBER_CFG:END ===
        assertListEquals(system, "ateng.boot.mybatis-plus.tenant.ignore-tables",
                "sys_tenant", "sys_tenant_package", "sys_tenant_package_menu",
                "sys_menu", "sys_dict_type", "sys_dict_data", "flyway_schema_history");
        List<String> excludeParams = new ArrayList<>();
        for (int i = 0; i < 128; i++) {
            Object val = system.getProperty("ateng.boot.web.operate-log.default-exclude-params[" + i + "]");
            if (val == null) {
                break;
            }
            excludeParams.add(val.toString());
        }
        assertThat(excludeParams)
                .contains("appSecret", "secondarySecret", "webhookSecret", "secondaryWebhookSecret",
                        "passcode", "shareToken", "shareAccessToken",
                        "secretConfig", "webhookUrl", "accessKeySecret", "smtpPassword",
                        "receivers", "variables", "testReceiver", "uploadToken", "params",
                        "clientSecret", "client_secret", "privateKeyPem",
                        "code", "codeVerifier", "code_verifier", "idToken", "id_token",
                        "idTokenHint", "id_token_hint", "rawSecret", "refreshToken",
                        "refresh_token", "accessToken", "access_token",
                        "apiV3Key", "privateKey", "alipayPublicKey", "wechatPayPublicKey",
                        "appCertContent", "alipayCertContent", "alipayRootCertContent", "mockSecret",
                        "sourcePassword", "ownerPassword", "userPassword",
                        "newOwnerPassword", "newUserPassword", "pdfPassword", "decryptPassword",
                        "apiKey", "customHeaders", "customHeadersJson",
                        "jsCode", "phoneCode", "sessionKey", "secretConfigJson",
                        "identityToken", "authorizationCode", "applePrivateKeyPem", "revokeToken", "extractCode",
                        "deviceSecret", "signature",
                        "captchaCode", "websiteTrap", "previewToken");
        // === EXT:JOB_CFG:START ===
        assertThat(excludeParams).contains("workerHmacSecret", "workerStaticToken", "proxySharedSecret");
        // === EXT:JOB_CFG:END ===
        List<String> xssExcludeUrls = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            Object val = system.getProperty("ateng.boot.web.xss.exclude-urls[" + i + "]");
            if (val == null) {
                break;
            }
            xssExcludeUrls.add(val.toString());
        }
        // === EXT:PAY_CFG:START ===
        assertThat(xssExcludeUrls).contains("/public/ext/pay/notify/**");
        // === EXT:PAY_CFG:END ===
        // === EXT:JOB_CFG:START ===
        assertThat(xssExcludeUrls).contains("/admin/ext/job/console/**");
        // === EXT:JOB_CFG:END ===
        assertForbiddenPrefixes(system, "ateng.solid.auth.");
    }

    @Test
    @DisplayName("Slice 5: deploy/compose/.env.example 应当将 SOLID_S3_PRESIGN_ENDPOINT 置通用对象存储段且位于 Cloud 段之前")
    void shouldPlaceS3PresignEndpointInGeneralStorageSectionOfEnvExample() throws IOException {
        Path envExample = locateServerRoot().resolve("deploy/compose/.env.example");
        assertThat(Files.isRegularFile(envExample)).isTrue();
        String content = Files.readString(envExample, StandardCharsets.UTF_8);

        int presignIdx = content.indexOf("SOLID_S3_PRESIGN_ENDPOINT=");
        int cloudSectionIdx = content.indexOf("# 8. Cloud 微服务模式 Nacos 配置");

        assertThat(presignIdx).isGreaterThan(-1);
        assertThat(cloudSectionIdx).isGreaterThan(presignIdx);
    }

    private static void assertPropertiesMatch(PropertySource<?> source, Map<String, Object> expected) {
        expected.forEach((key, value) ->
                assertThat(source.getProperty(key)).as("配置键 %s 不匹配", key).isEqualTo(value));
    }

    private static void assertKeysNotNull(PropertySource<?> source, String... keys) {
        for (String key : keys) {
            assertThat(source.getProperty(key)).as("配置键 %s 不应为空", key).isNotNull();
        }
    }

    private static void assertListEquals(PropertySource<?> source, String prefix, String... expected) {
        for (int i = 0; i < expected.length; i++) {
            assertThat(source.getProperty(prefix + "[" + i + "]"))
                    .as("YAML 列表项 %s[%d] 不匹配", prefix, i)
                    .isEqualTo(expected[i]);
        }
        assertThat(source.getProperty(prefix + "[" + expected.length + "]"))
                .as("YAML 列表 %s 超出预期长度 %d", prefix, expected.length)
                .isNull();
    }

    private static void assertForbiddenPrefixes(PropertySource<?> source, String... prefixes) {
        assertThat(source).isInstanceOf(EnumerablePropertySource.class);
        for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
            for (String prefix : prefixes) {
                assertThat(name).as("配置集不应跨壳包含属性键: %s", name).doesNotStartWith(prefix);
            }
        }
    }

    private static PropertySource<?> loadYaml(Path path, String name) throws IOException {
        List<PropertySource<?>> sources = YAML_LOADER.load(name, new FileSystemResource(path));
        assertThat(sources).as("YAML 必须且仅包含单个文档: %s", path).hasSize(1);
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
