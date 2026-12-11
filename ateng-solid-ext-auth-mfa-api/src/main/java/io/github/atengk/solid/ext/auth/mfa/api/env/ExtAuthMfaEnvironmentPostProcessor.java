package io.github.atengk.solid.ext.auth.mfa.api.env;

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
 * {@code ext-auth-mfa} 单开关联动前置环境处理器。
 * <p>
 * 当 {@code ateng.solid.ext.auth-mfa.enabled=true} 时，以最低优先级（{@code addLast}，允许运维在 YAML 覆盖
 * TOTP 算法、位数等细节）兜底注入 {@code ateng.boot.mfa.enabled=true} 与分布式防重放前缀
 * {@code solid:mfa:replay:}；当扩展处于关闭态或未显式开启时，完全不插入任何属性覆盖，
 * 避免压制下游二开业务模块（{@code biz-*}）独立启用 {@code ateng-boot-mfa}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
public class ExtAuthMfaEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 开启态低优先级默认兜底属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtAuthMfaDefaults";

    /**
     * 执行优先级（紧靠配置文件与环境变量解析之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 20;

    static final String EXT_ENABLED_KEY = "ateng.solid.ext.auth-mfa.enabled";
    static final String BOOT_ENABLED_KEY = "ateng.boot.mfa.enabled";
    static final String BOOT_REPLAY_KEY_PREFIX_KEY = "ateng.boot.mfa.replay.key-prefix";
    static final String DEFAULT_REPLAY_KEY_PREFIX = "solid:mfa:replay:";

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

        Map<String, Object> defaults = new LinkedHashMap<>(4);
        defaults.put(BOOT_ENABLED_KEY, Boolean.TRUE);
        defaults.put(BOOT_REPLAY_KEY_PREFIX_KEY, DEFAULT_REPLAY_KEY_PREFIX);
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
