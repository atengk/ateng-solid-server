package io.github.atengk.solid.ext.i18n.runtime.autoconfigure;

import io.github.atengk.boot.i18n.autoconfigure.AtengI18nAutoConfiguration;
import io.github.atengk.boot.i18n.cache.I18nL2CacheStore;
import io.github.atengk.boot.i18n.properties.I18nProperties;
import io.github.atengk.boot.i18n.spi.I18nMessageLoader;
import io.github.atengk.boot.i18n.spi.I18nScopeResolver;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.i18n.runtime.cache.ReadOnlyRedisI18nL2CacheStore;
import io.github.atengk.solid.ext.i18n.runtime.descriptor.SolidI18nExtensionDescriptor;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.runtime.scope.TenantAwareI18nScopeResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * {@code ext-i18n-runtime} 前置自动装配，在 {@link AtengI18nAutoConfiguration} 之前介入以完成描述符注册、
 * 租户作用域解析器定制以及无权威 DB Loader 消费壳的只读 L2 防空哨兵投毒适配器装配。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration(
        afterName = {
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "io.github.atengk.solid.ext.i18n.autoconfigure.ExtI18nAutoConfiguration"
        },
        before = AtengI18nAutoConfiguration.class
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.i18n", name = "enabled", havingValue = "true")
@EnableConfigurationProperties({SolidExtI18nProperties.class, I18nProperties.class})
public class ExtI18nRuntimePreAutoConfiguration {

    /**
     * 注册多语言扩展单源描述符（登录前零数据库、零跨服 RPC 透出静态配置）。
     *
     * @param properties 多语言扩展配置属性
     * @return {@link SolidI18nExtensionDescriptor} 实例
     */
    @Bean
    @ConditionalOnMissingBean(name = "extI18nDescriptor")
    public SolidExtensionDescriptor extI18nDescriptor(SolidExtI18nProperties properties) {
        return new SolidI18nExtensionDescriptor(properties);
    }

    /**
     * 注册租户感知的多语言作用域解析器（平台或空上下文返回 {@code ["0"]}，其余返回 {@code [tenantId, "0"]}）。
     *
     * @return {@link TenantAwareI18nScopeResolver} 实例
     */
    @Bean
    @ConditionalOnMissingBean(I18nScopeResolver.class)
    public I18nScopeResolver tenantAwareI18nScopeResolver() {
        return new TenantAwareI18nScopeResolver();
    }

    /**
     * 无权威 DB {@link I18nMessageLoader} 消费壳（如 {@code cloud-auth}）专属只读 Redis L2 缓存配置。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnBean(type = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnProperty(
            prefix = "ateng.boot.i18n.cache",
            name = "redis-enabled",
            havingValue = "true",
            matchIfMissing = true
    )
    static class ReadOnlyRedisL2CacheConfiguration {

        /**
         * 当容器尚无权威数据库 {@link I18nMessageLoader} 时注册只读 L2 适配器，避免写入空哨兵污染集群。
         *
         * @param stringRedisTemplate Redis 字符串模板
         * @param i18nProperties      底座国际化属性
         * @return {@link ReadOnlyRedisI18nL2CacheStore} 实例
         */
        @Bean
        @ConditionalOnMissingBean({I18nMessageLoader.class, I18nL2CacheStore.class})
        @ConditionalOnProperty(
                prefix = "ateng.boot.i18n",
                name = "enabled",
                havingValue = "true",
                matchIfMissing = true
        )
        public I18nL2CacheStore readOnlyRedisI18nL2CacheStore(
                StringRedisTemplate stringRedisTemplate,
                I18nProperties i18nProperties
        ) {
            return new ReadOnlyRedisI18nL2CacheStore(stringRedisTemplate, i18nProperties);
        }
    }
}
