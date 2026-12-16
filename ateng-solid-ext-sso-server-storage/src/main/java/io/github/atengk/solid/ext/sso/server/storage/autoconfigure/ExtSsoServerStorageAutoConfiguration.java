package io.github.atengk.solid.ext.sso.server.storage.autoconfigure;

import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.storage.controller.SsoClientController;
import io.github.atengk.solid.ext.sso.server.storage.controller.SsoGrantController;
import io.github.atengk.solid.ext.sso.server.storage.controller.SsoJwkKeyController;
import io.github.atengk.solid.ext.sso.server.storage.controller.SsoPersonalGrantController;
import io.github.atengk.solid.ext.sso.server.storage.guard.ExtSsoStorageProdFailFastGuard;
import io.github.atengk.solid.ext.sso.server.storage.listener.SsoStoragePostLogoutHook;
import io.github.atengk.solid.ext.sso.server.storage.listener.SsoUserDeletedListener;
import io.github.atengk.solid.ext.sso.server.storage.service.RemoteSsoServerRuntimeServiceImpl;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoClientService;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoCorsOriginsProjector;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoGrantService;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoJwkKeyService;
import io.github.atengk.solid.ext.sso.server.storage.support.LocalSsoJwkInitLock;
import io.github.atengk.solid.ext.sso.server.storage.support.NoopSsoRuntimeSyncPublisher;
import io.github.atengk.solid.ext.sso.server.storage.support.RedisSsoRuntimeSyncPublisher;
import io.github.atengk.solid.ext.sso.server.storage.support.RedissonSsoJwkInitLock;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoJwkInitLock;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoRuntimeSyncPublisher;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoStorageAccessSupport;
import org.mybatis.spring.annotation.MapperScan;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Set;

/**
 * {@code ext-sso-server-storage} 企业统一身份源持久化、平台 JWK 托管、治理台与个人撤权自动装配入口。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration(afterName = {
        "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "io.github.atengk.boot.redis.autoconfigure.AtengRedisAutoConfiguration",
        "org.redisson.spring.starter.RedissonAutoConfiguration",
        "org.redisson.spring.starter.RedissonAutoConfigurationV2",
        "org.redisson.spring.starter.RedissonAutoConfigurationV4",
        "io.github.atengk.solid.ext.sso.server.auth.autoconfigure.ExtSsoServerAuthAutoConfiguration"
})
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtSsoServerProperties.class)
@MapperScan("io.github.atengk.solid.ext.sso.server.storage.mapper")
@Import({
        SsoStorageAccessSupport.class,
        ExtSsoStorageProdFailFastGuard.class,
        SsoCorsOriginsProjector.class,
        SsoJwkKeyService.class,
        SsoClientService.class,
        SsoGrantService.class,
        RemoteSsoServerRuntimeServiceImpl.class,
        SsoUserDeletedListener.class,
        SsoStoragePostLogoutHook.class,
        SsoClientController.class,
        SsoGrantController.class,
        SsoJwkKeyController.class,
        SsoPersonalGrantController.class
})
public class ExtSsoServerStorageAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "sso-server";

    /**
     * 统一身份源独立 Flyway 迁移执行顺位
     */
    public static final int SSO_SERVER_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 110;

    /**
     * 平台全局免租户过滤表集合（JWK 签名密钥由平台统一托管，无 {@code tenant_id} 列）
     */
    private static final Set<String> TENANT_IGNORE_TABLES = Set.of("ext_sso_jwk_key");

    /**
     * 注册同库双生态独立 Flyway 迁移模块。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extSsoServerFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(SSO_SERVER_FLYWAY_ORDER)
                .build();
    }

    /**
     * 编程式注册平台全局免租户过滤表 {@code ext_sso_jwk_key}，避免修改各壳 YAML 静态白名单。
     *
     * @return {@link TenantIgnoreTableProvider}
     */
    @Bean
    @ConditionalOnClass(TenantIgnoreTableProvider.class)
    public TenantIgnoreTableProvider extSsoServerTenantIgnoreTableProvider() {
        return () -> TENANT_IGNORE_TABLES;
    }

    /**
     * 注册统一身份源扩展描述符兜底 Bean：单体壳由认证切片优先注册，微服务 {@code cloud-system} 壳由本 Bean 宣告启用。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extSsoServerDescriptor")
    public SolidExtensionDescriptor extSsoServerDescriptor() {
        return new SolidExtensionDescriptor() {
            @Override
            public String getExtensionId() {
                return EXTENSION_ID;
            }

            @Override
            public boolean exposeBeforeLogin() {
                return false;
            }

            @Override
            public boolean isMonolithOnlyForFrontend() {
                return false;
            }

            @Override
            public boolean isTenantPackageGated() {
                return false;
            }
        };
    }

    /**
     * 当类路径存在 {@link RedissonClient} 时，在 Bean 实例化阶段延迟解析分布式锁，否则回落单机锁。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
    @ConditionalOnClass(name = "org.redisson.api.RedissonClient")
    static class RedissonLockConfiguration {

        @Bean
        @ConditionalOnMissingBean(SsoJwkInitLock.class)
        public SsoJwkInitLock ssoJwkInitLock(
                ObjectProvider<Environment> environmentProvider,
                ObjectProvider<RedissonClient> redissonClientProvider,
                SolidExtSsoServerProperties properties
        ) {
            RedissonClient redissonClient = isRedisEnabled(environmentProvider) && redissonClientProvider != null
                    ? redissonClientProvider.getIfAvailable()
                    : null;
            return redissonClient != null
                    ? new RedissonSsoJwkInitLock(redissonClient, properties)
                    : new LocalSsoJwkInitLock();
        }
    }

    /**
     * 类路径缺失 {@link RedissonClient} 时装配基于 {@code ReentrantLock} 的单机 JWK 初始化锁兜底。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
    @ConditionalOnMissingClass("org.redisson.api.RedissonClient")
    static class LocalLockFallbackConfiguration {

        @Bean
        @ConditionalOnMissingBean(SsoJwkInitLock.class)
        public SsoJwkInitLock localSsoJwkInitLock() {
            return new LocalSsoJwkInitLock();
        }
    }

    /**
     * 当类路径存在 {@link StringRedisTemplate} 时，在 Bean 实例化阶段延迟解析运行态同步发布器，否则回落空操作发布器。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
    @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
    static class RedisSyncPublisherConfiguration {

        @Bean
        @ConditionalOnMissingBean(SsoRuntimeSyncPublisher.class)
        public SsoRuntimeSyncPublisher ssoRuntimeSyncPublisher(
                ObjectProvider<Environment> environmentProvider,
                ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                SolidExtSsoServerProperties properties
        ) {
            StringRedisTemplate redisTemplate = isRedisEnabled(environmentProvider) && redisTemplateProvider != null
                    ? redisTemplateProvider.getIfAvailable()
                    : null;
            return redisTemplate != null
                    ? new RedisSsoRuntimeSyncPublisher(redisTemplate, properties)
                    : new NoopSsoRuntimeSyncPublisher();
        }
    }

    /**
     * 类路径缺失 {@link StringRedisTemplate} 时装配空操作运行态同步发布器兜底。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
    @ConditionalOnMissingClass("org.springframework.data.redis.core.StringRedisTemplate")
    static class NoopSyncPublisherFallbackConfiguration {

        @Bean
        @ConditionalOnMissingBean(SsoRuntimeSyncPublisher.class)
        public SsoRuntimeSyncPublisher noopSsoRuntimeSyncPublisher() {
            return new NoopSsoRuntimeSyncPublisher();
        }
    }

    private static boolean isRedisEnabled(ObjectProvider<Environment> environmentProvider) {
        Environment env = environmentProvider != null ? environmentProvider.getIfAvailable() : null;
        return env == null || !Boolean.FALSE.equals(env.getProperty("ateng.boot.redis.enabled", Boolean.class, Boolean.TRUE));
    }
}
