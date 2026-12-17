package io.github.atengk.solid.ext.i18n.runtime.env;

import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ext-i18n} 与 {@code ateng-boot-i18n} 单开关联动及 Redis 命名空间隔离环境后置处理器。
 *
 * <p>仅在最低优先级默认属性源中注入推导值，保障显式 YAML 或环境变量覆盖优先；
 * 刻意不写入 {@code supported-locales}，保持默认为空以支持后台运行期热增语种无需重启。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtI18nEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 动态多语言低优先级默认属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtI18nDefaults";

    /**
     * 执行优先级（紧接在文档扩展之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 17;

    static final String EXT_I18N_ENABLED_KEY = "ateng.solid.ext.i18n.enabled";
    static final String EXT_I18N_DEFAULT_LOCALE_KEY = "ateng.solid.ext.i18n.default-locale";
    static final String BOOT_I18N_ENABLED_KEY = "ateng.boot.i18n.enabled";
    static final String BOOT_I18N_DEFAULT_SCOPE_KEY = "ateng.boot.i18n.default-scope";
    static final String BOOT_I18N_DEFAULT_LOCALE_KEY = "ateng.boot.i18n.default-locale";
    static final String BOOT_I18N_REDIS_KEY_PREFIX_KEY = "ateng.boot.i18n.cache.redis-key-prefix";
    static final String BOOT_I18N_CLUSTER_TOPIC_KEY = "ateng.boot.i18n.cluster.topic";

    private static final String SOLID_REDIS_PREFIX_PROPERTY = "ateng.boot.redis.key-prefix";
    private static final String SOLID_REDIS_PREFIX_ENV = "SOLID_REDIS_KEY_PREFIX";
    private static final String DEFAULT_REDIS_PREFIX = "solid:";
    private static final String I18N_KEY_SUFFIX = "i18n:";
    private static final String I18N_INVALIDATE_TOPIC_SUFFIX = "i18n:cache:invalidate";

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment == null) {
            return;
        }
        MutablePropertySources propertySources = environment.getPropertySources();
        propertySources.remove(DEFAULTS_PROPERTY_SOURCE_NAME);

        // 1. 显式推导底座总开关（默认关闭），防止 ateng-boot-i18n 默认 enabled=true 在未启用扩展时意外激活
        boolean i18nEnabled = isTrue(environment, EXT_I18N_ENABLED_KEY);
        String defaultLocale = SolidExtI18nProperties.normalizeLocaleTag(
                readTrimmedText(environment, EXT_I18N_DEFAULT_LOCALE_KEY)
        );
        String redisNamespace = resolveNormalizedRedisPrefix(environment);

        // 2. 注入低优先级默认值；不设置 supported-locales 以支持运行期热增语种无需重启
        Map<String, Object> defaults = new LinkedHashMap<>(6);
        defaults.put(BOOT_I18N_ENABLED_KEY, i18nEnabled);
        defaults.put(BOOT_I18N_DEFAULT_SCOPE_KEY, String.valueOf(SolidConstants.PLATFORM_TENANT_ID));
        defaults.put(BOOT_I18N_DEFAULT_LOCALE_KEY, defaultLocale);
        defaults.put(BOOT_I18N_REDIS_KEY_PREFIX_KEY, redisNamespace + I18N_KEY_SUFFIX);
        defaults.put(BOOT_I18N_CLUSTER_TOPIC_KEY, redisNamespace + I18N_INVALIDATE_TOPIC_SUFFIX);

        propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
    }

    private static String resolveNormalizedRedisPrefix(ConfigurableEnvironment environment) {
        String prefix = readTrimmedText(environment, SOLID_REDIS_PREFIX_PROPERTY);
        if (prefix == null) {
            prefix = readTrimmedText(environment, SOLID_REDIS_PREFIX_ENV);
        }
        if (prefix == null) {
            return DEFAULT_REDIS_PREFIX;
        }
        return prefix.endsWith(":") ? prefix : prefix + ":";
    }

    private static boolean isTrue(ConfigurableEnvironment environment, String key) {
        try {
            return Boolean.TRUE.equals(Binder.get(environment).bind(key, Boolean.class).orElse(null));
        } catch (Exception ex) {
            String raw = environment.getProperty(key);
            return StringUtils.hasText(raw) && Boolean.parseBoolean(raw.trim());
        }
    }

    private static String readTrimmedText(ConfigurableEnvironment environment, String key) {
        try {
            String bound = Binder.get(environment).bind(key, String.class).orElse(null);
            if (StringUtils.hasText(bound)) {
                return bound.trim();
            }
        } catch (Exception ignored) {
            String raw = environment.getProperty(key);
            if (StringUtils.hasText(raw)) {
                return raw.trim();
            }
        }
        return null;
    }
}
