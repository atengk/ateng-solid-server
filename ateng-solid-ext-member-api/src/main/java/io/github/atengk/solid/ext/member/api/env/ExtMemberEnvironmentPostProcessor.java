package io.github.atengk.solid.ext.member.api.env;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.BindResult;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ext-member} 与 {@code ateng-boot-wechat-mp} 及共享短信、邮件、通知底座联动前置环境处理器。
 * <p>
 * 1. 向独立低优先级默认属性源 {@link #WECHAT_DEFAULTS_PROPERTY_SOURCE_NAME} 写入点分前缀
 * {@code ateng.boot.wechat.mp.enabled}（压制底座 {@code matchIfMissing = true}）、
 * {@code ateng.boot.wechat.mp.fallback-to-default = false} 及带环境前缀的 {@code token.key-prefix}；<br>
 * 2. 以纯字符串属性键参与共享默认属性源 {@link #SHARED_MESSAGING_DEFAULTS_PROPERTY_SOURCE_NAME}，
 * 与 {@code ExtAuthOtpEnvironmentPostProcessor}、{@code ExtMessageEnvironmentPostProcessor}
 * 对称执行 {@code ateng.boot.sms.enabled} 三方布尔 OR 推导，零跨扩展编译依赖并保留既有 {@code ext-message} 扩展默认键。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-24
 */
public class ExtMemberEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 微信小程序底座低优先级默认属性源名称
     */
    public static final String WECHAT_DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtMemberWechatDefaults";

    /**
     * 共享短信、邮件与通知底座开启态低优先级默认属性源名称
     */
    public static final String SHARED_MESSAGING_DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidSharedMessagingDefaults";

    /**
     * 共享社交底座低优先级默认属性源名称（与 {@code ExtAuthSocialEnvironmentPostProcessor} 对称共用）
     */
    public static final String SHARED_SOCIAL_DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidSharedSocialDefaults";

    /**
     * 执行优先级（紧随 {@code ExtMessageEnvironmentPostProcessor} 之后执行）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 18;

    static final String MEMBER_ENABLED_KEY = "ateng.solid.ext.member.enabled";
    static final String MEMBER_SMS_ENABLED_KEY = "ateng.solid.ext.member.sms.enabled";
    static final String AUTH_OTP_ENABLED_KEY = "ateng.solid.ext.auth-otp.enabled";
    static final String AUTH_OTP_SMS_ENABLED_KEY = "ateng.solid.ext.auth-otp.sms.enabled";
    static final String AUTH_OTP_EMAIL_ENABLED_KEY = "ateng.solid.ext.auth-otp.email.enabled";
    static final String LEGACY_SOLID_SMS_ENABLED_KEY = "SOLID_SMS_ENABLED";
    static final String MESSAGE_ENABLED_KEY = "ateng.solid.ext.message.enabled";

    static final String BOOT_MAIL_HOST_KEY = "ateng.boot.mail.host";
    static final String SPRING_MAIL_HOST_KEY = "spring.mail.host";
    static final String BOOT_MAIL_ACCOUNTS_KEY = "ateng.boot.mail.accounts";
    static final String BOOT_REDIS_KEY_PREFIX_KEY = "ateng.boot.redis.key-prefix";
    static final String ENV_REDIS_KEY_PREFIX_KEY = "SOLID_REDIS_KEY_PREFIX";
    static final String DEFAULT_REDIS_KEY_PREFIX = "solid:";

    static final String BOOT_WECHAT_MP_ENABLED_KEY = "ateng.boot.wechat.mp.enabled";
    static final String BOOT_WECHAT_MP_FALLBACK_TO_DEFAULT_KEY = "ateng.boot.wechat.mp.fallback-to-default";
    static final String BOOT_WECHAT_MP_TOKEN_KEY_PREFIX_KEY = "ateng.boot.wechat.mp.token.key-prefix";

    static final String BOOT_SMS_ENABLED_KEY = "ateng.boot.sms.enabled";
    static final String BOOT_MAIL_ENABLED_KEY = "ateng.boot.mail.enabled";
    static final String BOOT_NOTIFICATION_ENABLED_KEY = "ateng.boot.notification.enabled";

    static final String AUTH_SOCIAL_ENABLED_KEY = "ateng.solid.ext.auth-social.enabled";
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

        boolean memberEnabled = isTrue(environment, MEMBER_ENABLED_KEY);
        boolean memberSmsOn = memberEnabled && isTrue(environment, MEMBER_SMS_ENABLED_KEY);

        // 1. 写入独立微信小程序低优先级默认属性源（压制 matchIfMissing=true 并禁默认凭证回落）
        propertySources.remove(WECHAT_DEFAULTS_PROPERTY_SOURCE_NAME);
        Map<String, Object> wechatDefaults = new LinkedHashMap<>(4);
        wechatDefaults.put(BOOT_WECHAT_MP_ENABLED_KEY, memberEnabled);
        wechatDefaults.put(BOOT_WECHAT_MP_FALLBACK_TO_DEFAULT_KEY, false);
        wechatDefaults.put(BOOT_WECHAT_MP_TOKEN_KEY_PREFIX_KEY, resolveRedisKeyPrefix(environment) + "wechat:mp:");
        propertySources.addLast(new MapPropertySource(WECHAT_DEFAULTS_PROPERTY_SOURCE_NAME, wechatDefaults));

        // 2. 协同更新共享发信底座默认属性源，同时保留 ExtMessageEnvironmentPostProcessor 写入的附加默认键
        boolean otpEnabled = isTrue(environment, AUTH_OTP_ENABLED_KEY);
        boolean otpSmsOn = (otpEnabled && isTrue(environment, AUTH_OTP_SMS_ENABLED_KEY))
                || isRawEnvTrue(environment, LEGACY_SOLID_SMS_ENABLED_KEY);
        boolean otpMailOn = otpEnabled && isTrue(environment, AUTH_OTP_EMAIL_ENABLED_KEY);
        boolean msgOn = isTrue(environment, MESSAGE_ENABLED_KEY);
        boolean hasStaticMail = hasNonBlankText(environment, BOOT_MAIL_HOST_KEY)
                || hasNonBlankText(environment, SPRING_MAIL_HOST_KEY)
                || hasNonBlankUnderPrefix(environment, BOOT_MAIL_ACCOUNTS_KEY);

        PropertySource<?> existingMessaging = propertySources.remove(SHARED_MESSAGING_DEFAULTS_PROPERTY_SOURCE_NAME);
        Map<String, Object> messagingDefaults = new LinkedHashMap<>(8);
        if (msgOn && existingMessaging instanceof MapPropertySource existingMapSource) {
            existingMapSource.getSource().forEach((key, value) -> {
                if (!BOOT_SMS_ENABLED_KEY.equals(key)
                        && !BOOT_MAIL_ENABLED_KEY.equals(key)
                        && !BOOT_NOTIFICATION_ENABLED_KEY.equals(key)) {
                    messagingDefaults.put(key, value);
                }
            });
        }
        messagingDefaults.put(BOOT_SMS_ENABLED_KEY, otpSmsOn || msgOn || memberSmsOn);
        messagingDefaults.put(BOOT_MAIL_ENABLED_KEY, otpMailOn || msgOn || hasStaticMail);
        messagingDefaults.put(BOOT_NOTIFICATION_ENABLED_KEY, msgOn);
        propertySources.addLast(new MapPropertySource(SHARED_MESSAGING_DEFAULTS_PROPERTY_SOURCE_NAME, messagingDefaults));

        // 3. 对称更新共享社交底座默认属性源（ext-member || ext-auth-social，压制 matchIfMissing=true 并默认关闭高危开关）
        boolean authSocialEnabled = isTrue(environment, AUTH_SOCIAL_ENABLED_KEY);
        boolean legacySocialBootOn = isRawEnvTrue(environment, LEGACY_SOLID_SOCIAL_BOOT_ENABLED_KEY);
        propertySources.remove(SHARED_SOCIAL_DEFAULTS_PROPERTY_SOURCE_NAME);
        Map<String, Object> socialDefaults = new LinkedHashMap<>(4);
        socialDefaults.put(BOOT_SOCIAL_ENABLED_KEY, memberEnabled || authSocialEnabled || legacySocialBootOn);
        socialDefaults.put(BOOT_SOCIAL_CONTROLLER_ENABLED_KEY, false);
        socialDefaults.put(BOOT_SOCIAL_SESSION_AUTO_ISSUE_KEY, false);
        propertySources.addLast(new MapPropertySource(SHARED_SOCIAL_DEFAULTS_PROPERTY_SOURCE_NAME, socialDefaults));
    }

    private static String resolveRedisKeyPrefix(ConfigurableEnvironment environment) {
        String configured = resolveFirstNonBlank(environment, BOOT_REDIS_KEY_PREFIX_KEY, ENV_REDIS_KEY_PREFIX_KEY);
        String prefix = StringUtils.hasText(configured) ? configured.trim() : DEFAULT_REDIS_KEY_PREFIX;
        return prefix.endsWith(":") ? prefix : prefix + ":";
    }

    private static String resolveFirstNonBlank(ConfigurableEnvironment environment, String... keys) {
        for (String key : keys) {
            try {
                String bound = Binder.get(environment).bind(key, String.class).orElse(null);
                if (StringUtils.hasText(bound)) {
                    return bound;
                }
            } catch (Exception ignored) {
                // Binder 绑定失败时回退常规环境变量解析
            }
            String raw = environment.getProperty(key);
            if (StringUtils.hasText(raw)) {
                return raw;
            }
        }
        return null;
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

    private static boolean hasNonBlankText(ConfigurableEnvironment environment, String key) {
        try {
            String bound = Binder.get(environment).bind(key, String.class).orElse(null);
            if (StringUtils.hasText(bound)) {
                return true;
            }
        } catch (Exception ignored) {
            // Binder 绑定失败时回退常规属性解析
        }
        return StringUtils.hasText(environment.getProperty(key));
    }

    private static boolean hasNonBlankUnderPrefix(ConfigurableEnvironment environment, String prefix) {
        try {
            BindResult<Map<String, Object>> result = Binder.get(environment)
                    .bind(prefix, Bindable.mapOf(String.class, Object.class));
            if (result.isBound() && containsNonBlankValue(result.get())) {
                return true;
            }
        } catch (Exception ignored) {
            // 嵌套结构无法直接映射为 Map 时回退枚举属性源遍历
        }

        String dotPrefix = prefix + ".";
        String bracketPrefix = prefix + "[";
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String name : enumerable.getPropertyNames()) {
                    if (name != null && (name.startsWith(dotPrefix) || name.startsWith(bracketPrefix))) {
                        String resolved = environment.getProperty(name);
                        if (StringUtils.hasText(resolved)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean containsNonBlankValue(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Map<?, ?> map) {
            for (Object entryValue : map.values()) {
                if (containsNonBlankValue(entryValue)) {
                    return true;
                }
            }
            return false;
        }
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (containsNonBlankValue(item)) {
                    return true;
                }
            }
            return false;
        }
        return StringUtils.hasText(String.valueOf(value));
    }
}
