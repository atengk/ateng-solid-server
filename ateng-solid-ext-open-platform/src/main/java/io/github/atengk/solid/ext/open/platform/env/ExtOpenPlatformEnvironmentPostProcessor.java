package io.github.atengk.solid.ext.open.platform.env;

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
 * {@code ext-open-platform} 单开关联动前置环境处理器。
 * <p>
 * 当 {@code ateng.solid.ext.open-platform.enabled=true} 时，以最低优先级（{@code addLast}，允许运维在 YAML 覆盖）
 * 联动注入 {@code ateng.boot.webhook.enabled=true}、标准退避重试阶梯（{@code 10s, 1m, 5m, 30m, 2h}）与响应体拦截上限
 * {@code 16KB}；当扩展关闭或未显式开启时零属性注入，完全不干扰下游 {@code biz-*} 独立使用 {@code ateng-boot-webhook}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class ExtOpenPlatformEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 开启态低优先级默认兜底属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtOpenPlatformDefaults";

    /**
     * 执行优先级（紧靠配置文件与环境变量解析之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 20;

    static final String EXT_ENABLED_KEY = "ateng.solid.ext.open-platform.enabled";
    static final String BOOT_WEBHOOK_ENABLED_KEY = "ateng.boot.webhook.enabled";
    static final String BOOT_WEBHOOK_RETRY_MAX_ATTEMPTS_KEY = "ateng.boot.webhook.retry.max-attempts";
    static final String BOOT_WEBHOOK_RETRY_SCHEDULE_PREFIX = "ateng.boot.webhook.retry.schedule";
    static final String BOOT_WEBHOOK_MAX_RESPONSE_BYTES_KEY = "ateng.boot.webhook.security.max-response-bytes";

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
        if (!extEnabled) {
            return;
        }

        Map<String, Object> defaults = new LinkedHashMap<>(8);
        defaults.put(BOOT_WEBHOOK_ENABLED_KEY, Boolean.TRUE);
        defaults.put(BOOT_WEBHOOK_RETRY_MAX_ATTEMPTS_KEY, 6);
        defaults.put(BOOT_WEBHOOK_RETRY_SCHEDULE_PREFIX + "[0]", "10s");
        defaults.put(BOOT_WEBHOOK_RETRY_SCHEDULE_PREFIX + "[1]", "1m");
        defaults.put(BOOT_WEBHOOK_RETRY_SCHEDULE_PREFIX + "[2]", "5m");
        defaults.put(BOOT_WEBHOOK_RETRY_SCHEDULE_PREFIX + "[3]", "30m");
        defaults.put(BOOT_WEBHOOK_RETRY_SCHEDULE_PREFIX + "[4]", "2h");
        defaults.put(BOOT_WEBHOOK_MAX_RESPONSE_BYTES_KEY, "16KB");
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
