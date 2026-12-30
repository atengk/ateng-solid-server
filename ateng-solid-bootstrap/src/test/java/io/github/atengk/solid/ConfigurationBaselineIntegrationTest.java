package io.github.atengk.solid;

import com.zaxxer.hikari.HikariDataSource;
import io.github.atengk.boot.core.enums.AsyncExecutionMode;
import io.github.atengk.boot.core.properties.AsyncPoolProperties;
import io.github.atengk.boot.core.properties.AsyncProperties;
import io.github.atengk.boot.core.properties.CoreProperties;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.observability.properties.ObservabilityProperties;
import io.github.atengk.boot.redis.cache.twolevel.l1.L1MemoryCacheFactory;
import io.github.atengk.boot.redis.properties.RedisProperties;
import io.github.atengk.boot.satoken.properties.SaTokenProperties;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.web.cors.DefaultCorsOriginProvider;
import io.github.atengk.boot.web.dict.EnumDictionaryRegistry;
import io.github.atengk.boot.web.idempotent.aspect.IdempotentAspect;
import io.github.atengk.boot.web.idempotent.properties.IdempotentProperties;
import io.github.atengk.boot.web.properties.WebProperties;
import io.github.atengk.boot.web.ratelimit.aspect.RateLimiterAspect;
import io.github.atengk.boot.web.ratelimit.properties.RateLimiterProperties;
import io.github.atengk.solid.auth.properties.SolidAuthProperties;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.SpringDomainEventPublisher;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.system.properties.SolidSystemProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.unit.DataSize;

import javax.sql.DataSource;
import java.io.IOException;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 双模配置基线与强类型配置装配集成测试（离线 H2 test Profile 启动，验证 3 组 solid 属性、底座安全基线及 Bean 装配）。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@SpringBootTest(classes = SolidApplication.class)
@ActiveProfiles("test")
class ConfigurationBaselineIntegrationTest {

    @Autowired
    private SolidTenantProperties solidTenantProperties;

    @Autowired
    private SolidAuthProperties solidAuthProperties;

    @Autowired
    private SolidSystemProperties solidSystemProperties;

    @Autowired
    private AsyncProperties asyncProperties;

    @Autowired
    private SaTokenProperties saTokenProperties;

    @Autowired
    private MybatisPlusProperties mybatisPlusProperties;

    @Autowired
    private DomainEventPublisher domainEventPublisher;

    @Autowired
    private EnumDictionaryRegistry enumDictionaryRegistry;

    @Autowired
    private CoreProperties coreProperties;

    @Autowired
    private WebProperties webProperties;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Environment environment;

    @Autowired
    private ObjectProvider<RateLimiterAspect> rateLimiterAspectProvider;

    @Autowired
    private ObjectProvider<IdempotentAspect> idempotentAspectProvider;

    @Test
    @DisplayName("应当正确扫描并绑定 solid 三组按域内聚的 @ConfigurationProperties Bean")
    void shouldBindAllSolidPropertiesBeans() {
        assertThat(solidTenantProperties.isEnabled()).isFalse();
        assertThat(solidTenantProperties.getStatusCacheTtl()).isEqualTo(Duration.ofSeconds(60));

        assertThat(solidAuthProperties.isCaptchaEnabled()).isFalse();
        assertThat(solidAuthProperties.getSessionHandleSecret())
                .isEqualTo("ateng-solid-test-session-handle-secret-key");
        assertThat(solidAuthProperties.getDesktopSessionTimeout()).isEqualTo(Duration.ofDays(7));
        assertThat(solidAuthProperties.getDesktopSessionActiveTimeout()).isEqualTo(Duration.ofHours(24));

        assertThat(solidSystemProperties.getInit().isEnabled()).isTrue();
        assertThat(solidSystemProperties.getInit().getSuperAdminUsername()).isEqualTo("superadmin");
        assertThat(solidSystemProperties.getInit().getSuperAdminNickname()).isEqualTo("超级管理员");
        assertThat(solidSystemProperties.getInit().getSuperAdminPassword()).isEqualTo("Ateng@Test2026");

        assertThat(solidSystemProperties.getDataScope().getMaxDeptInSize()).isEqualTo(1000);
        assertThat(solidSystemProperties.getUser().getImportMaxRows()).isEqualTo(500);
        assertThat(solidSystemProperties.getUser().getMaxConcurrentImports()).isEqualTo(2);
        assertThat(solidSystemProperties.getUser().getImportFeedbackTtl()).isEqualTo(Duration.ofMinutes(15));
        assertThat(solidSystemProperties.getCache().getDictTtl()).isEqualTo(Duration.ofMinutes(30));
        assertThat(solidSystemProperties.getCache().getConfigTtl()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    @DisplayName("应当正确绑定密码慢哈希专用平台线程池与 Sa-Token / MyBatis-Plus / Storage 安全基线")
    void shouldBindInfrastructureBaselineSettings() {
        AsyncPoolProperties hashPool = asyncProperties.getPools().get("password-hash");
        assertThat(hashPool).isNotNull();
        assertThat(hashPool.getMode()).isEqualTo(AsyncExecutionMode.PLATFORM);
        assertThat(hashPool.getCorePoolSize()).isEqualTo(4);
        assertThat(hashPool.getMaxPoolSize()).isEqualTo(6);
        assertThat(hashPool.getQueueCapacity()).isEqualTo(1000);

        assertThat(saTokenProperties.getPrimaryLoginType()).isEqualTo("admin");
        assertThat(saTokenProperties.getSuperAdminRoles()).containsExactly("super_admin");
        assertThat(saTokenProperties.getToken().isShare()).isFalse();
        assertThat(saTokenProperties.getPermissionCache().isTenantScoped()).isTrue();
        assertThat(saTokenProperties.getTenant().getHeaderName()).isEqualTo("X-Tenant-Id");
        assertThat(saTokenProperties.getTenant().isAllowAnonymousHeader()).isFalse();
        assertThat(saTokenProperties.getTenant().isAllowSuperAdminSwitch()).isTrue();
        assertThat(saTokenProperties.getTenant().getPlatformTenantIds()).containsExactly("0");

        assertThat(mybatisPlusProperties.getDataPermission().isEnabled()).isTrue();
        assertThat(mybatisPlusProperties.getDataPermission().getFailureStrategy().name()).isEqualTo("DENY_ALL");
        assertThat(mybatisPlusProperties.getTenant().isEnabled()).isFalse();
        assertThat(mybatisPlusProperties.getCrypto().getSecretKey())
                .isEqualTo("ateng-solid-test-deterministic-key-32b");

        StorageProperties storageProperties = Binder.get(environment)
                .bind("ateng.boot.storage", StorageProperties.class)
                .get();
        assertThat(storageProperties.getType()).isEqualTo("s3");
        assertThat(storageProperties.getS3().isPathStyle()).isTrue();
        assertThat(storageProperties.getS3().isAutoCreateBucket()).isTrue();
        assertThat(storageProperties.getLocal().isDownloadEndpointEnabled()).isTrue();
        assertThat(storageProperties.getLocal().isUploadEndpointEnabled()).isFalse();
        assertThat(storageProperties.getLocal().isWhitelistPresignedDownload()).isTrue();
        assertThat(storageProperties.getLocal().isWhitelistPresignedUpload()).isFalse();
        assertThat(storageProperties.getGuard().isEnabled()).isTrue();
        assertThat(storageProperties.getGuard().isStrictMagicCheck()).isTrue();
        assertThat(storageProperties.getGuard().getAllowedExtensions()).isEmpty();
        assertThat(storageProperties.getGuard().getMaxFileSize()).isEqualTo(DataSize.ofMegabytes(500));
    }

    @Test
    @DisplayName("应当正确装配 HikariCP 离线连接池、优雅停机策略与多环境分层配置基线")
    void shouldBindPoolAndMultiEnvironmentBaseline() throws IOException, ClassNotFoundException {
        assertThat(Class.forName("org.apache.commons.pool2.impl.GenericObjectPoolConfig")).isNotNull();
        assertThat(Class.forName("com.github.benmanes.caffeine.cache.Caffeine")).isNotNull();
        assertThat(L1MemoryCacheFactory.isCaffeinePresent()).isTrue();

        assertThat(dataSource).isInstanceOf(HikariDataSource.class);
        HikariDataSource hikari = (HikariDataSource) dataSource;
        assertThat(hikari.getPoolName()).isEqualTo("ateng-solid-hikari");
        assertThat(hikari.getMinimumIdle()).isEqualTo(1);
        assertThat(hikari.getMaximumPoolSize()).isEqualTo(5);
        assertThat(hikari.getConnectionTimeout()).isEqualTo(10_000L);
        assertThat(hikari.getValidationTimeout()).isEqualTo(3_000L);

        assertThat(environment.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(environment.getProperty("spring.flyway.enabled", Boolean.class)).isTrue();
        assertThat(coreProperties.getSlowAlert().getDefaultThreshold()).isEqualTo(Duration.ofMillis(500));
        assertThat(webProperties.getShutdown().getMvcEndpointEnabled()).isFalse();
        assertThat(webProperties.getShutdown().isActuatorEndpointEnabled()).isTrue();
        assertThat(webProperties.getShutdown().isEnabled()).isFalse();
        assertThat(webProperties.getShutdown().getDrainTimeout()).isEqualTo(Duration.ZERO);
        assertThat(webProperties.getSlowRequest().getExcludeUrls()).contains("/actuator/pre-stop");
        assertThat(webProperties.getPayloadLog().isEnabled()).isFalse();
        assertThat(webProperties.getCors().isEnabled()).isFalse();
        assertThat(webProperties.getCors().getAllowedCustomSchemes()).isEmpty();
        assertThat(webProperties.getTrustedProxies()).isEmpty();
        assertThat(webProperties.getOperateLog().getDefaultExcludeParams())
                .contains("password", "phone", "email", "adminPassword", "configValue",
                        "clientSecret", "client_secret", "secondarySecret", "privateKeyPem",
                        "code", "codeVerifier", "code_verifier", "idToken", "id_token",
                        "idTokenHint", "id_token_hint", "rawSecret", "refreshToken",
                        "refresh_token", "accessToken", "access_token",
                        "jsCode", "phoneCode", "sessionKey", "secretConfigJson",
                        "identityToken", "authorizationCode", "applePrivateKeyPem", "revokeToken");

        ObservabilityProperties observabilityProperties = Binder.get(environment)
                .bind("ateng.boot.observability", ObservabilityProperties.class)
                .get();
        assertThat(observabilityProperties.isEnabled()).isTrue();
        assertThat(observabilityProperties.getHealth().getCacheTtl()).isEqualTo(Duration.ZERO);
        assertThat(observabilityProperties.getHealth().getRedis().isEnabled()).isFalse();
        assertThat(observabilityProperties.getHealth().getStorage().isEnabled()).isFalse();
        assertThat(observabilityProperties.getMetrics().getCommonTags()).containsEntry("env", "test");
        assertThat(observabilityProperties.getSecurity().isLockdownEnabled()).isTrue();
        assertThat(observabilityProperties.getSecurity().isManagementContextEnabled()).isTrue();
        assertThat(observabilityProperties.getSecurity().getWhitelistedEndpoints())
                .containsExactly("health", "info", "prometheus");
        RateLimiterProperties rateLimiterProperties = Binder.get(environment)
                .bind("ateng.boot.web.ratelimit", RateLimiterProperties.class)
                .get();
        assertThat(rateLimiterProperties.isEnabled()).isFalse();
        assertThat(rateLimiterProperties.getKeyPrefix()).isEqualTo("solid:rate_limit:");
        assertThat(rateLimiterProperties.isFailOpen()).isTrue();
        assertThat(rateLimiterProperties.isIncludeHeaders()).isTrue();
        assertThat(rateLimiterAspectProvider.getIfAvailable()).isNull();

        IdempotentProperties idempotentProperties = Binder.get(environment)
                .bind("ateng.boot.web.idempotent", IdempotentProperties.class)
                .get();
        assertThat(idempotentProperties.isEnabled()).isFalse();
        assertThat(idempotentProperties.getKeyPrefix()).isEqualTo("solid:idempotent:");
        assertThat(idempotentProperties.isFailOpen()).isTrue();
        assertThat(idempotentAspectProvider.getIfAvailable()).isNull();

        assertThat(asyncProperties.isWaitForTasksToCompleteOnShutdown()).isTrue();
        assertThat(asyncProperties.getAwaitTermination()).isEqualTo(Duration.ofSeconds(5));
        RedisProperties redisProperties = Binder.get(environment)
                .bind("ateng.boot.redis", RedisProperties.class)
                .get();
        assertThat(redisProperties.getKeyPrefix()).isEqualTo("solid:");
        assertThat(redisProperties.getRedisson().getPingConnectionInterval()).isEqualTo(Duration.ofSeconds(30));
        assertThat(redisProperties.getRedisson().getLockWatchdogTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(redisProperties.getTwoLevel().isEnabled()).isTrue();
        assertThat(redisProperties.getTwoLevel().getL1().getDefaultMaxSize()).isEqualTo(5000L);
        assertThat(redisProperties.getTwoLevel().getL1().getDefaultTtl()).isEqualTo(Duration.ofMinutes(5));
        assertThat(redisProperties.getTwoLevel().getL1().getMaxSizes())
                .containsEntry("satoken:permissions", 5000L)
                .containsEntry("dict", 2000L)
                .containsEntry("config", 5000L);
        assertThat(redisProperties.getTwoLevel().getL1().getTtls())
                .containsEntry("satoken:permissions", Duration.ofMinutes(5))
                .containsEntry("dict", Duration.ofMinutes(5))
                .containsEntry("config", Duration.ofMinutes(5));
        assertThat(redisProperties.getTwoLevel().getL2().getDefaultTtl()).isEqualTo(Duration.ofMinutes(30));
        assertThat(redisProperties.getTwoLevel().getL2().isCacheNullValues()).isTrue();
        assertThat(redisProperties.getTwoLevel().getL2().getNullTtl()).isEqualTo(Duration.ofMinutes(5));
        assertThat(redisProperties.getTwoLevel().getL2().isJitterEnabled()).isTrue();
        assertThat(redisProperties.getTwoLevel().getL2().getMaxJitter()).isEqualTo(Duration.ofSeconds(60));
        assertThat(redisProperties.getTwoLevel().getL2().getTtls())
                .containsEntry("satoken:permissions", Duration.ofMinutes(30));
        assertThat(mybatisPlusProperties.getBlockAttack().isEnabled()).isTrue();
        assertThat(mybatisPlusProperties.getSlowSql().isEnabled()).isTrue();
        assertThat(mybatisPlusProperties.getSqlLog().isEnabled()).isFalse();

        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> baseSources = loader.load("base", new ClassPathResource("application.yml"));
        assertThat(baseSources).hasSize(1);
        PropertySource<?> base = baseSources.getFirst();
        assertThat(base.getProperty("server.port")).isEqualTo("${SOLID_SERVER_PORT:28100}");
        assertThat(base.getProperty("spring.flyway.locations[0]"))
                .isEqualTo("classpath:db/migration/system/{vendor}");
        assertThat(base.getProperty("spring.flyway.locations[1]"))
                .isNull();
        assertThat(base.getProperty("ateng.boot.web.ratelimit.enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.boot.web.ratelimit.key-prefix"))
                .isEqualTo("${SOLID_REDIS_KEY_PREFIX:solid:}rate_limit:");
        assertThat(base.getProperty("ateng.boot.web.ratelimit.fail-open")).isEqualTo(true);
        assertThat(base.getProperty("ateng.boot.web.idempotent.enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.boot.web.idempotent.key-prefix"))
                .isEqualTo("${SOLID_REDIS_KEY_PREFIX:solid:}idempotent:");
        assertThat(base.getProperty("ateng.boot.web.idempotent.fail-open")).isEqualTo(true);
        assertThat(base.getProperty("sa-token.dynamic-active-timeout")).isEqualTo(true);
        assertThat(base.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health,info,prometheus");
        assertThat(base.getProperty("management.endpoint.health.probes.enabled")).isEqualTo(true);
        assertThat(base.getProperty("management.endpoint.health.group.liveness.include"))
                .isEqualTo("livenessState,ping");
        assertThat(base.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,dynamicDatasource,redis");
        assertThat(base.getProperty("management.health.db.enabled")).isEqualTo(false);
        assertThat(base.getProperty("management.info.env.enabled")).isEqualTo(false);
        assertThat(base.getProperty("management.info.build.enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.boot.web.shutdown.actuator-endpoint-enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.boot.web.shutdown.mvc-endpoint-enabled")).isEqualTo(false);
        assertThat(base.getProperty("ateng.boot.web.slow-request.exclude-urls[0]")).isEqualTo("/actuator/pre-stop");
        assertThat(base.getProperty("ateng.boot.observability.health.cache-ttl")).isEqualTo("15s");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[0]")).isEqualTo("health");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[1]")).isEqualTo("info");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[2]"))
                .isEqualTo("prometheus");
        assertThat(base.getProperty("ateng.solid.auth.captcha-enabled"))
                .isEqualTo("${SOLID_AUTH_CAPTCHA_ENABLED:true}");
        assertThat(base.getProperty("ateng.solid.auth.desktop-session-timeout"))
                .isEqualTo("${SOLID_AUTH_DESKTOP_SESSION_TIMEOUT:7d}");
        assertThat(base.getProperty("ateng.solid.auth.desktop-session-active-timeout"))
                .isEqualTo("${SOLID_AUTH_DESKTOP_SESSION_ACTIVE_TIMEOUT:24h}");
        assertThat(base.getProperty("ateng.boot.web.cors.allowed-custom-schemes"))
                .isEqualTo("${SOLID_CORS_ALLOWED_CUSTOM_SCHEMES:}");
        assertThat(resolveBooleanPlaceholder(base, "ateng.solid.auth.captcha-enabled", "SOLID_AUTH_CAPTCHA_ENABLED", null))
                .isTrue();
        assertThat(resolveBooleanPlaceholder(base, "ateng.solid.auth.captcha-enabled", "SOLID_AUTH_CAPTCHA_ENABLED", "false"))
                .isFalse();
        assertThat(base.getProperty("ateng.boot.mybatis-plus.tenant.enabled"))
                .isEqualTo("${SOLID_TENANT_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.tenant.enabled"))
                .isEqualTo("${SOLID_TENANT_ENABLED:false}");
        assertThat(resolveBooleanPlaceholder(base, "ateng.boot.mybatis-plus.tenant.enabled", "SOLID_TENANT_ENABLED", null))
                .isFalse();
        assertThat(resolveBooleanPlaceholder(base, "ateng.boot.mybatis-plus.tenant.enabled", "SOLID_TENANT_ENABLED", "true"))
                .isTrue();
        assertThat(resolveBooleanPlaceholder(base, "ateng.solid.tenant.enabled", "SOLID_TENANT_ENABLED", null))
                .isFalse();
        assertThat(resolveBooleanPlaceholder(base, "ateng.solid.tenant.enabled", "SOLID_TENANT_ENABLED", "true"))
                .isTrue();

        List<PropertySource<?>> testSources = loader.load("test", new ClassPathResource("application-test.yml"));
        assertThat(testSources).hasSize(1);
        PropertySource<?> testYaml = testSources.getFirst();
        assertThat(testYaml.getProperty("ateng.boot.flyway.vendor.resolve-h2-compatibility-mode")).isEqualTo(true);
        assertThat(testYaml.getProperty("ateng.boot.web.ratelimit.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.boot.web.idempotent.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("management.endpoint.health.show-details")).isEqualTo("always");
        assertThat(testYaml.getProperty("management.endpoint.health.group.liveness.show-details")).isEqualTo("always");
        assertThat(testYaml.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,dynamicDatasource");
        assertThat(testYaml.getProperty("management.endpoint.health.group.readiness.show-details"))
                .isEqualTo("always");
        assertThat(testYaml.getProperty("ateng.boot.observability.health.cache-ttl")).isEqualTo("0s");
        assertThat(testYaml.getProperty("ateng.boot.observability.health.redis.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.boot.observability.health.storage.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.boot.observability.metrics.common-tags.env")).isEqualTo("test");

        List<PropertySource<?>> devSources = loader.load("dev", new ClassPathResource("application-dev.yml"));
        assertThat(devSources).hasSize(1);
        PropertySource<?> devYaml = devSources.getFirst();
        assertThat(devYaml.getProperty("spring.config.import"))
                .isEqualTo("optional:classpath:application-local.yml");
        assertThat(devYaml.getProperty("ateng.boot.web.cors.allowed-origins[0]"))
                .isEqualTo("http://127.0.0.1:${SOLID_DEV_WEB_PORT:28000}");
        assertThat(devYaml.getProperty("ateng.boot.web.cors.allowed-origins[1]"))
                .isEqualTo("http://localhost:${SOLID_DEV_WEB_PORT:28000}");
        assertThat(devYaml.getProperty("ateng.boot.web.cors.allowed-custom-schemes"))
                .isEqualTo("${SOLID_CORS_ALLOWED_CUSTOM_SCHEMES:}");
        assertThat(devYaml.getProperty("spring.datasource.hikari.maximum-pool-size")).isEqualTo(10);
        assertThat(devYaml.getProperty("spring.data.redis.lettuce.pool.max-active")).isEqualTo(8);
        assertThat(devYaml.getProperty("ateng.boot.redis.redisson.connection-pool-size")).isEqualTo(16);
        assertThat(devYaml.getProperty("management.endpoint.health.show-details")).isEqualTo("always");
        assertThat(devYaml.getProperty("management.endpoint.health.group.liveness.show-details")).isEqualTo("always");
        assertThat(devYaml.getProperty("management.endpoint.health.group.readiness.show-details")).isEqualTo("always");
        assertThat(devYaml.getProperty("ateng.boot.observability.metrics.common-tags.env")).isEqualTo("dev");

        List<PropertySource<?>> prodSources = loader.load("prod", new ClassPathResource("application-prod.yml"));
        assertThat(prodSources).hasSize(1);
        PropertySource<?> prod = prodSources.getFirst();
        assertThat(prod.getProperty("spring.datasource.driver-class-name")).isEqualTo("${SOLID_DB_DRIVER:}");
        assertThat(prod.getProperty("spring.datasource.url")).isEqualTo("${SOLID_DB_URL}");
        assertThat(prod.getProperty("spring.datasource.username")).isEqualTo("${SOLID_DB_USERNAME}");
        assertThat(prod.getProperty("spring.datasource.password")).isEqualTo("${SOLID_DB_PASSWORD}");
        assertThat(prod.getProperty("spring.data.redis.host")).isEqualTo("${SOLID_REDIS_HOST}");
        assertThat(prod.getProperty("spring.data.redis.password")).isEqualTo("${SOLID_REDIS_PASSWORD}");
        assertThat(prod.getProperty("ateng.boot.mybatis-plus.crypto.secret-key"))
                .isEqualTo("${SOLID_CRYPTO_SECRET_KEY}");
        assertThat(prod.getProperty("ateng.boot.satoken.token.active-timeout"))
                .isEqualTo("${SOLID_SATOKEN_ACTIVE_TIMEOUT:30m}");
        assertThat(prod.getProperty("ateng.boot.web.cors.allow-credentials"))
                .isEqualTo("${SOLID_CORS_ALLOW_CREDENTIALS:false}");
        assertThat(prod.getProperty("ateng.boot.web.cors.allowed-custom-schemes"))
                .isEqualTo("${SOLID_CORS_ALLOWED_CUSTOM_SCHEMES:}");
        assertThat(prod.getProperty("ateng.solid.auth.desktop-session-timeout"))
                .isEqualTo("${SOLID_AUTH_DESKTOP_SESSION_TIMEOUT:7d}");
        assertThat(prod.getProperty("ateng.solid.auth.desktop-session-active-timeout"))
                .isEqualTo("${SOLID_AUTH_DESKTOP_SESSION_ACTIVE_TIMEOUT:24h}");

        // B97: 默认空列表 Fail-Closed 拒绝自定义 Scheme，显式 Opt-in 后才放行合法自定义 Origin
        WebProperties.CorsProperties defaultCors = new WebProperties.CorsProperties();
        defaultCors.setAllowedOrigins(List.of("tauri://localhost"));
        DefaultCorsOriginProvider closedProvider = new DefaultCorsOriginProvider(defaultCors);
        assertThat(closedProvider.isAllowed("tauri://localhost")).isFalse();

        WebProperties.CorsProperties optInCors = new WebProperties.CorsProperties();
        optInCors.setAllowedCustomSchemes(List.of("tauri"));
        optInCors.setAllowedOrigins(List.of("tauri://localhost"));
        DefaultCorsOriginProvider optInProvider = new DefaultCorsOriginProvider(optInCors);
        assertThat(optInProvider.isAllowed("tauri://localhost")).isTrue();
        assertThat(optInProvider.isAllowed("javascript://localhost")).isFalse();
        assertThat(prod.getProperty("ateng.boot.storage.s3.presign-endpoint")).isEqualTo("${SOLID_S3_PRESIGN_ENDPOINT:}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.region")).isEqualTo("${SOLID_S3_REGION:us-east-1}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.domain")).isEqualTo("${SOLID_S3_DOMAIN:}");
        assertThat(prod.getProperty("ateng.boot.storage.local.base-path"))
                .isEqualTo("${SOLID_STORAGE_LOCAL_PATH:/opt/app/data/storage}");
        assertThat(prod.getProperty("ateng.solid.auth.session-handle-secret"))
                .isEqualTo("${SOLID_AUTH_SESSION_HANDLE_SECRET}");
        assertThat(prod.getProperty("spring.flyway.enabled")).isEqualTo("${SOLID_FLYWAY_ENABLED:false}");
        assertThat(prod.getProperty("ateng.boot.core.logging.file.enabled"))
                .isEqualTo("${SOLID_LOG_FILE_ENABLED:true}");
        assertThat(prod.getProperty("ateng.boot.web.payload-log.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("ateng.boot.mybatis-plus.sql-log.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("ateng.boot.core.slow-alert.include-args")).isEqualTo(false);
        assertThat(prod.getProperty("ateng.boot.web.trusted-proxies")).isEqualTo("${SOLID_TRUSTED_PROXIES:}");
        assertThat(prod.getProperty("ateng.boot.mybatis-plus.tenant.enabled")).isEqualTo("${SOLID_TENANT_ENABLED:false}");
        assertThat(prod.getProperty("ateng.solid.init.super-admin-password"))
                .isEqualTo("${SOLID_INIT_SUPER_ADMIN_PASSWORD:}");
        assertThat(prod.getProperty("management.server.port")).isEqualTo("${SOLID_MANAGEMENT_PORT:29100}");
        assertThat(prod.getProperty("management.server.address")).isEqualTo("${SOLID_MANAGEMENT_ADDRESS:127.0.0.1}");
        assertThat(prod.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("${SOLID_ACTUATOR_EXPOSURE_INCLUDE:health,info,prometheus,preStop}");
        assertThat(prod.getProperty("management.endpoint.health.show-details"))
                .isEqualTo("${SOLID_ACTUATOR_SHOW_DETAILS:never}");
        assertThat(prod.getProperty("management.endpoint.health.group.liveness.show-details"))
                .isEqualTo("${SOLID_ACTUATOR_SHOW_DETAILS:never}");
        assertThat(prod.getProperty("management.endpoint.health.group.readiness.show-details"))
                .isEqualTo("${SOLID_ACTUATOR_SHOW_DETAILS:never}");
        assertThat(prod.getProperty("ateng.boot.observability.metrics.common-tags.env")).isEqualTo("prod");
        assertThat(prod.getProperty("ateng.boot.observability.security.stealth-mode")).isEqualTo(true);
        assertThat(prod.getProperty("ateng.boot.observability.security.token")).isEqualTo("${SOLID_ACTUATOR_TOKEN:}");
        assertThat(prod.getProperty("ateng.boot.observability.security.allowed-ip-ranges"))
                .isEqualTo("${SOLID_ACTUATOR_ALLOWED_IPS:127.0.0.1,::1}");
        assertThat(prod.getProperty("ateng.boot.observability.security.trusted-proxies"))
                .isEqualTo("${SOLID_TRUSTED_PROXIES:}");
    }

    @Test
    @DisplayName("应当默认装配 SpringDomainEventPublisher 并扫描注册全部 IBaseEnum 枚举字典")
    void shouldWireCoreInfrastructureBeans() {
        assertThat(domainEventPublisher).isInstanceOf(SpringDomainEventPublisher.class);
        assertThat(enumDictionaryRegistry.getAllOptions()).hasSizeGreaterThanOrEqualTo(6);
    }

    private boolean resolveBooleanPlaceholder(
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
}
