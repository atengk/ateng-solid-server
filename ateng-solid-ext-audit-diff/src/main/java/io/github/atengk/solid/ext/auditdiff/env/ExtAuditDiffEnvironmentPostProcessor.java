package io.github.atengk.solid.ext.auditdiff.env;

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
 * {@code ext-audit-diff} 单开关联动前置环境处理器。
 * <p>
 * 底座 {@code AtengAuditDiffAutoConfiguration} 对 {@code ateng.boot.audit-diff.enabled} 采用了
 * {@code matchIfMissing = true} 策略，因此本处理器在最低优先级属性源 {@link #DEFAULTS_PROPERTY_SOURCE_NAME}
 * 中始终根据 {@code ateng.solid.ext.audit-diff.enabled} 显式推导并注入 {@code ateng.boot.audit-diff.enabled}
 * （关闭态为 {@code false}，启用态为 {@code true} 并锁定异步、提交后触发、未改不记与默认截断阈值）；
 * 如应用配置文件或测试属性显式指定了底层键，高优先级显式配置仍自动胜出。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class ExtAuditDiffEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 低优先级默认兜底属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtAuditDiffDefaults";

    /**
     * 执行优先级（紧靠配置文件与环境变量解析之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 20;

    static final String EXT_ENABLED_KEY = "ateng.solid.ext.audit-diff.enabled";
    static final String BOOT_ENABLED_KEY = "ateng.boot.audit-diff.enabled";
    static final String BOOT_AFTER_COMMIT_KEY = "ateng.boot.audit-diff.dispatch.after-commit";
    static final String BOOT_ASYNC_KEY = "ateng.boot.audit-diff.dispatch.async";
    static final String BOOT_RECORD_UNCHANGED_KEY = "ateng.boot.audit-diff.record-when-unchanged";
    static final String BOOT_MAX_VALUE_LENGTH_KEY = "ateng.boot.audit-diff.max-value-length";
    static final String BOOT_MAX_DIFF_ITEMS_KEY = "ateng.boot.audit-diff.max-diff-items";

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

        boolean extEnabled = Boolean.TRUE.equals(bindBooleanOrNull(environment, EXT_ENABLED_KEY));
        Map<String, Object> defaults = new LinkedHashMap<>(8);
        defaults.put(BOOT_ENABLED_KEY, extEnabled);
        if (extEnabled) {
            defaults.put(BOOT_AFTER_COMMIT_KEY, Boolean.TRUE);
            defaults.put(BOOT_ASYNC_KEY, Boolean.TRUE);
            defaults.put(BOOT_RECORD_UNCHANGED_KEY, Boolean.FALSE);
            defaults.put(BOOT_MAX_VALUE_LENGTH_KEY, 2048);
            defaults.put(BOOT_MAX_DIFF_ITEMS_KEY, 200);
        }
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
