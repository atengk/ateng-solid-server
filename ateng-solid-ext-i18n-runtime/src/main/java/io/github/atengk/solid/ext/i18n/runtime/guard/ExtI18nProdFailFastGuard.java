package io.github.atengk.solid.ext.i18n.runtime.guard;

import io.github.atengk.boot.i18n.properties.I18nProperties;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 生产环境启用 {@code ext-i18n} 启动期守卫。
 *
 * <p>在 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*} 环境下启用多语言扩展时：
 * Cloud 分布式态强制要求 {@code StringRedisTemplate}、L2 缓存与集群广播全部就绪否则 Fail-Fast；
 * 单体态允许平滑降级为 L1 + DB 启动并输出 {@code WARN} 提醒。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtI18nProdFailFastGuard implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(ExtI18nProdFailFastGuard.class);

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    private static final String NACOS_DISCOVERY_ENABLED_KEY = "spring.cloud.nacos.discovery.enabled";
    private static final String DUBBO_CONSUMER_ENABLED_KEY = "ateng.solid.cloud.dubbo.consumer-enabled";
    private static final String DUBBO_PROVIDER_ENABLED_KEY = "ateng.solid.cloud.dubbo.provider-enabled";
    private static final String DUBBO_REGISTRY_ADDRESS_KEY = "dubbo.registry.address";

    private static final String BOOT_I18N_ENABLED_KEY = "ateng.boot.i18n.enabled";
    private static final String BOOT_I18N_REDIS_ENABLED_KEY = "ateng.boot.i18n.cache.redis-enabled";
    private static final String BOOT_I18N_CLUSTER_ENABLED_KEY = "ateng.boot.i18n.cluster.enabled";

    private final SolidExtI18nProperties extProperties;
    private final ObjectProvider<I18nProperties> bootI18nPropertiesProvider;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;

    /**
     * 构建生产启动守卫。
     *
     * @param extProperties              多语言扩展配置属性
     * @param bootI18nPropertiesProvider 底座国际化配置属性提供器
     * @param environment                Spring 环境对象
     * @param beanFactory                Bean 工厂（用于无强耦合检测 {@code StringRedisTemplate}）
     */
    public ExtI18nProdFailFastGuard(
            SolidExtI18nProperties extProperties,
            ObjectProvider<I18nProperties> bootI18nPropertiesProvider,
            Environment environment,
            ListableBeanFactory beanFactory
    ) {
        this.extProperties = extProperties;
        this.bootI18nPropertiesProvider = bootI18nPropertiesProvider;
        this.environment = environment;
        this.beanFactory = beanFactory;
    }

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境多语言运行基线检查（扩展关闭或非生产 Profile 直接放行）。
     *
     * @throws IllegalStateException 当生产 Cloud 分布式态缺少必要 Redis L2 或集群失效广播能力时抛出
     */
    public void validate() {
        if (extProperties == null || !extProperties.isEnabled() || !isProductionProfile(environment)) {
            return;
        }

        I18nProperties bootProps = bootI18nPropertiesProvider != null
                ? bootI18nPropertiesProvider.getIfAvailable()
                : null;
        boolean bootEnabled = bootProps != null
                ? bootProps.isEnabled()
                : readBoolean(BOOT_I18N_ENABLED_KEY, true);
        boolean redisEnabled = bootProps != null && bootProps.getCache() != null
                ? bootProps.getCache().isRedisEnabled()
                : readBoolean(BOOT_I18N_REDIS_ENABLED_KEY, true);
        boolean clusterEnabled = bootProps != null && bootProps.getCluster() != null
                ? bootProps.getCluster().isEnabled()
                : readBoolean(BOOT_I18N_CLUSTER_ENABLED_KEY, true);
        boolean hasRedisTemplate = hasStringRedisTemplateBean();

        List<String> missingItems = new ArrayList<>(4);
        if (!bootEnabled) {
            missingItems.add("ateng.boot.i18n.enabled=false");
        }
        if (!hasRedisTemplate) {
            missingItems.add("StringRedisTemplate Bean 缺失");
        }
        if (!redisEnabled) {
            missingItems.add("ateng.boot.i18n.cache.redis-enabled=false");
        }
        if (!clusterEnabled) {
            missingItems.add("ateng.boot.i18n.cluster.enabled=false");
        }
        if (missingItems.isEmpty()) {
            return;
        }

        String detail = String.join(", ", missingItems);
        if (isCloudDistributedMode(environment)) {
            throw new IllegalStateException(
                    "生产环境 Cloud 分布式态启用 ext-i18n 必须就绪底座国际化、Redis L2 共享缓存与集群失效广播，当前缺失: " + detail
            );
        }
        log.warn(
                "生产环境单体态启用 ext-i18n 检测到分布式缓存/广播未完整启用（{}），已平滑降级为 L1 + DB 模式运行；多副本水平扩容前请务必启用 Redis L2 与集群失效广播",
                detail
        );
    }

    private boolean isCloudDistributedMode(Environment env) {
        if (env == null) {
            return false;
        }
        return isEnvTrue(env, NACOS_DISCOVERY_ENABLED_KEY)
                || isEnvTrue(env, DUBBO_CONSUMER_ENABLED_KEY)
                || isEnvTrue(env, DUBBO_PROVIDER_ENABLED_KEY)
                || StringUtils.hasText(env.getProperty(DUBBO_REGISTRY_ADDRESS_KEY));
    }

    private boolean readBoolean(String key, boolean fallback) {
        if (environment == null) {
            return fallback;
        }
        Boolean value = environment.getProperty(key, Boolean.class);
        return value != null ? value : fallback;
    }

    private static boolean isEnvTrue(Environment env, String key) {
        return Boolean.TRUE.equals(env.getProperty(key, Boolean.class));
    }

    private boolean hasStringRedisTemplateBean() {
        ClassLoader classLoader = beanFactory != null
                ? beanFactory.getClass().getClassLoader()
                : getClass().getClassLoader();
        if (!ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, classLoader) || beanFactory == null) {
            return false;
        }
        try {
            Class<?> redisClass = ClassUtils.forName(STRING_REDIS_TEMPLATE_CLASS, classLoader);
            return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beanFactory, redisClass).length > 0;
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }

    private static boolean isProductionProfile(Environment env) {
        if (env == null) {
            return false;
        }
        for (String profile : env.getActiveProfiles()) {
            if (!StringUtils.hasText(profile)) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower)
                    || "production".equals(lower)
                    || lower.startsWith("prod-")
                    || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
    }
}
