package io.github.atengk.solid.ext.job.local.env;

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
 * 轻量定时任务扩展单开关防呆前置环境处理器。
 * <p>
 * 当 {@code ateng.solid.ext.job-local.enabled} 未显式置为 {@code true} 时，以最高优先级覆盖压低
 * 底座 {@code ateng.boot.job.local.enabled=false}，避免底座默认 {@code matchIfMissing=true} 在扩展关闭时
 * 意外创建调度线程池与扫描 {@code @LocalJob}；开启时则以最低优先级注入安全默认值（允许运维按需覆写）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
public class ExtJobLocalEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 关闭态高优先级覆盖属性源名称
     */
    public static final String OVERRIDE_PROPERTY_SOURCE_NAME = "atengSolidExtJobLocalOverride";

    /**
     * 开启态低优先级默认兜底属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtJobLocalDefaults";

    /**
     * 执行优先级（紧靠配置文件与环境变量解析之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 20;

    static final String EXT_ENABLED_KEY = "ateng.solid.ext.job-local.enabled";
    static final String BOOT_ENABLED_KEY = "ateng.boot.job.local.enabled";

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
        propertySources.remove(OVERRIDE_PROPERTY_SOURCE_NAME);
        propertySources.remove(DEFAULTS_PROPERTY_SOURCE_NAME);

        boolean extEnabled = Boolean.TRUE.equals(bindBooleanOrNull(environment, EXT_ENABLED_KEY));
        if (!extEnabled) {
            Map<String, Object> disabled = new LinkedHashMap<>(2);
            disabled.put(BOOT_ENABLED_KEY, Boolean.FALSE);
            propertySources.addFirst(new MapPropertySource(OVERRIDE_PROPERTY_SOURCE_NAME, disabled));
            return;
        }

        Map<String, Object> defaults = new LinkedHashMap<>(10);
        defaults.put(BOOT_ENABLED_KEY, Boolean.TRUE);
        defaults.put("ateng.boot.job.local.log-cleanup-interval", "0s");
        defaults.put("ateng.boot.job.local.cluster-sync.enabled", Boolean.TRUE);
        defaults.put("ateng.boot.job.local.cluster-sync.type", "AUTO");
        defaults.put("ateng.boot.job.local.actuator.enabled", Boolean.FALSE);
        defaults.put("ateng.boot.job.local.persist-cluster-locked-log", Boolean.FALSE);
        defaults.put("ateng.boot.job.local.allow-context-override-from-params", Boolean.FALSE);
        defaults.put("ateng.boot.job.local.prefer-database-config", Boolean.TRUE);
        propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
    }

    private static Boolean bindBooleanOrNull(ConfigurableEnvironment environment, String key) {
        try {
            return Binder.get(environment).bind(key, Boolean.class).orElse(null);
        } catch (Exception ex) {
            String raw = environment.getProperty(key);
            if (!StringUtils.hasText(raw)) {
                return null;
            }
            return Boolean.parseBoolean(raw.trim());
        }
    }
}
