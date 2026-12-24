package io.github.atengk.solid.ext.message.env;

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
 * {@code ext-message} 与共享短信、邮件及协同通知底座联动前置环境处理器。
 * <p>
 * 与 {@code ExtAuthOtpEnvironmentPostProcessor} 同源共享低优先级默认属性源
 * {@link #DEFAULTS_PROPERTY_SOURCE_NAME}，按纯字符串键探测双方开关、向下兼容环境变量
 * {@code SOLID_SMS_ENABLED} 及静态邮件配置（零对方扩展编译依赖），并仅在 {@code ext-message}
 * 开启时注入空静态渠道健康检查豁免、空账号邮件放行、负载均衡默认渠道与分布式限流安全默认值。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class ExtMessageEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 共享短信、邮件与通知底座开启态低优先级默认属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidSharedMessagingDefaults";

    /**
     * 执行优先级（紧随 {@code ExtAuthOtpEnvironmentPostProcessor} 之后执行）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 19;

    static final String AUTH_OTP_ENABLED_KEY = "ateng.solid.ext.auth-otp.enabled";
    static final String AUTH_OTP_SMS_ENABLED_KEY = "ateng.solid.ext.auth-otp.sms.enabled";
    static final String AUTH_OTP_EMAIL_ENABLED_KEY = "ateng.solid.ext.auth-otp.email.enabled";
    static final String LEGACY_SOLID_SMS_ENABLED_KEY = "SOLID_SMS_ENABLED";
    static final String MESSAGE_ENABLED_KEY = "ateng.solid.ext.message.enabled";
    static final String MEMBER_ENABLED_KEY = "ateng.solid.ext.member.enabled";
    static final String MEMBER_SMS_ENABLED_KEY = "ateng.solid.ext.member.sms.enabled";

    static final String BOOT_MAIL_HOST_KEY = "ateng.boot.mail.host";
    static final String SPRING_MAIL_HOST_KEY = "spring.mail.host";
    static final String BOOT_MAIL_ACCOUNTS_KEY = "ateng.boot.mail.accounts";
    static final String BOOT_SMS_DEFAULT_CHANNEL_KEY = "ateng.boot.sms.default-channel";
    static final String BOOT_SMS_CHANNELS_KEY = "ateng.boot.sms.channels";
    static final String REDIS_HOST_KEY = "spring.data.redis.host";
    static final String REDIS_URL_KEY = "spring.data.redis.url";

    static final String BOOT_SMS_ENABLED_KEY = "ateng.boot.sms.enabled";
    static final String BOOT_MAIL_ENABLED_KEY = "ateng.boot.mail.enabled";
    static final String BOOT_NOTIFICATION_ENABLED_KEY = "ateng.boot.notification.enabled";
    static final String BOOT_MAIL_ALLOW_EMPTY_ACCOUNTS_KEY = "ateng.boot.mail.allow-empty-accounts";
    static final String HEALTH_SMS_IGNORE_EMPTY_KEY = "ateng.boot.observability.health.sms.ignore-when-empty";
    static final String HEALTH_MAIL_IGNORE_EMPTY_KEY = "ateng.boot.observability.health.mail.ignore-when-empty";
    static final String NOTIFICATION_RATE_LIMIT_DISTRIBUTED_KEY = "ateng.boot.notification.rate-limit.distributed";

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

        boolean otpEnabled = isTrue(environment, AUTH_OTP_ENABLED_KEY);
        boolean otpSmsOn = (otpEnabled && isTrue(environment, AUTH_OTP_SMS_ENABLED_KEY))
                || isRawEnvTrue(environment, LEGACY_SOLID_SMS_ENABLED_KEY);
        boolean otpMailOn = otpEnabled && isTrue(environment, AUTH_OTP_EMAIL_ENABLED_KEY);
        boolean msgOn = isTrue(environment, MESSAGE_ENABLED_KEY);
        boolean memberSmsOn = isTrue(environment, MEMBER_ENABLED_KEY)
                && isTrue(environment, MEMBER_SMS_ENABLED_KEY);
        boolean hasStaticMail = hasNonBlankText(environment, BOOT_MAIL_HOST_KEY)
                || hasNonBlankText(environment, SPRING_MAIL_HOST_KEY)
                || hasNonBlankUnderPrefix(environment, BOOT_MAIL_ACCOUNTS_KEY);

        Map<String, Object> defaults = new LinkedHashMap<>(8);
        defaults.put(BOOT_SMS_ENABLED_KEY, otpSmsOn || msgOn || memberSmsOn);
        defaults.put(BOOT_MAIL_ENABLED_KEY, otpMailOn || msgOn || hasStaticMail);
        defaults.put(BOOT_NOTIFICATION_ENABLED_KEY, msgOn);

        if (msgOn) {
            defaults.put(HEALTH_SMS_IGNORE_EMPTY_KEY, true);
            defaults.put(HEALTH_MAIL_IGNORE_EMPTY_KEY, true);
            defaults.put(BOOT_MAIL_ALLOW_EMPTY_ACCOUNTS_KEY, true);
            if (!hasNonBlankText(environment, BOOT_SMS_DEFAULT_CHANNEL_KEY)
                    && !hasNonBlankUnderPrefix(environment, BOOT_SMS_CHANNELS_KEY)) {
                defaults.put(BOOT_SMS_DEFAULT_CHANNEL_KEY, "load-balance");
            }
            if (hasNonBlankText(environment, REDIS_HOST_KEY) || hasNonBlankText(environment, REDIS_URL_KEY)) {
                defaults.put(NOTIFICATION_RATE_LIMIT_DISTRIBUTED_KEY, true);
            }
        }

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
