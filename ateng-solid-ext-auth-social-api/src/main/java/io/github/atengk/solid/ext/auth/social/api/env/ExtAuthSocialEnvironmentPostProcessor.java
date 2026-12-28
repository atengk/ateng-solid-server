package io.github.atengk.solid.ext.auth.social.api.env;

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
 * {@code ext-auth-social} 与 {@code ext-member} 共享 {@code ateng-boot-social} 底座低优先级对称环境处理器。
 * <p>
 * 仅以纯字符串属性键读取 {@code ateng.solid.ext.auth-social.enabled}、{@code ateng.solid.ext.member.enabled}
 * 以及向下兼容环境变量 {@code SOLID_SOCIAL_BOOT_ENABLED}（零跨扩展编译依赖），
 * 在最低优先级属性源 {@link #DEFAULTS_PROPERTY_SOURCE_NAME} 中幂等写入布尔 OR 推导结果与安全默认值，
 * 压制底座 {@code matchIfMissing = true} 并允许下游高优先级 YAML/环境变量覆写。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-28
 */
public class ExtAuthSocialEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 共享社交底座低优先级默认属性源名称（与 {@code ExtMemberEnvironmentPostProcessor} 对称共用）
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidSharedSocialDefaults";

    /**
     * 执行优先级（紧随配置解析之后，早于 {@code ExtMemberEnvironmentPostProcessor} 的 {@code -18}）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 19;

    static final String AUTH_SOCIAL_ENABLED_KEY = "ateng.solid.ext.auth-social.enabled";
    static final String MEMBER_ENABLED_KEY = "ateng.solid.ext.member.enabled";
    static final String LEGACY_SOLID_SOCIAL_BOOT_ENABLED_KEY = "SOLID_SOCIAL_BOOT_ENABLED";

    static final String BOOT_SOCIAL_ENABLED_KEY = "ateng.boot.social.enabled";
    static final String BOOT_SOCIAL_CONTROLLER_ENABLED_KEY = "ateng.boot.social.controller.enabled";
    static final String BOOT_SOCIAL_SESSION_AUTO_ISSUE_KEY = "ateng.boot.social.session.auto-issue";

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

        boolean authSocialEnabled = isTrue(environment, AUTH_SOCIAL_ENABLED_KEY);
        boolean memberEnabled = isTrue(environment, MEMBER_ENABLED_KEY);
        boolean legacySocialBootOn = isRawEnvTrue(environment, LEGACY_SOLID_SOCIAL_BOOT_ENABLED_KEY);

        Map<String, Object> defaults = new LinkedHashMap<>(4);
        defaults.put(BOOT_SOCIAL_ENABLED_KEY, authSocialEnabled || memberEnabled || legacySocialBootOn);
        defaults.put(BOOT_SOCIAL_CONTROLLER_ENABLED_KEY, false);
        defaults.put(BOOT_SOCIAL_SESSION_AUTO_ISSUE_KEY, false);
        propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
    }

    private static boolean isTrue(ConfigurableEnvironment environment, String key) {
        try {
            return Boolean.TRUE.equals(Binder.get(environment).bind(key, Boolean.class).orElse(null));
        } catch (Exception ex) {
            return isRawEnvTrue(environment, key);
        }
    }

    private static boolean isRawEnvTrue(ConfigurableEnvironment environment, String key) {
        String raw = environment.getProperty(key);
        return StringUtils.hasText(raw) && Boolean.parseBoolean(raw.trim());
    }
}
