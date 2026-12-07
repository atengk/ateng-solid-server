package io.github.atengk.solid.ext.auth.otp.guard;

import io.github.atengk.boot.mail.template.MailTemplate;
import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import io.github.atengk.solid.ext.auth.otp.store.InMemoryOtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.support.ProdProfileSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

/**
 * 生产环境启用 {@code ext-auth-otp} 时的启动期 6 项 Fail-Fast 防呆守卫：
 * 彻底拦截无 Redis 单机孤岛、短信 {@code mock}/沙箱/漏模板及邮件 {@code dev-log-only} 等严重安全隐患流入生产。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@RequiredArgsConstructor
public class ExtAuthOtpProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String MOCK_CHANNEL_NAME = "mock";

    private final SolidExtAuthOtpProperties otpProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<SmsTemplate> smsTemplateProvider;
    private final ObjectProvider<SmsProperties> smsPropertiesProvider;
    private final ObjectProvider<MailTemplate> mailTemplateProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境 6 项硬阻断巡检（非生产或扩展关闭态自动放行）。
     */
    public void validate() {
        if (!otpProperties.isEnabled() || !ProdProfileSupport.isProdProfileActive(environment)) {
            return;
        }

        // 1. 严防生产多实例降级为单机内存孤岛存储
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-otp 时必须装配 StringRedisTemplate，严禁降级为单机内存存储"
            );
        }
        OtpCodeStore activeStore = beanFactory.getBeanProvider(OtpCodeStore.class).getIfAvailable();
        if (activeStore instanceof InMemoryOtpCodeStore) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-otp 时严禁装配单机内存存储 InMemoryOtpCodeStore，请检查 RedisOtpCodeStore 自动装配顺序"
            );
        }

        // 2~4. 短信通道启用时的模板底座、非 mock 渠道、非沙箱与模板编码硬校验
        SolidExtAuthOtpProperties.Sms sms = otpProperties.getSms();
        if (sms.isEnabled()) {
            if (smsTemplateProvider.getIfAvailable() == null) {
                throw new IllegalStateException(
                        "生产环境启用 ext-auth-otp 短信通道时必须启用并装配 SmsTemplate（请开启 ateng.boot.sms.enabled）"
                );
            }
            SmsProperties smsProperties = smsPropertiesProvider.getIfAvailable();
            String effectiveChannel = StringUtils.hasText(sms.getChannel())
                    ? sms.getChannel().trim()
                    : (smsProperties != null && StringUtils.hasText(smsProperties.getDefaultChannel())
                    ? smsProperties.getDefaultChannel().trim()
                    : "");
            if (!StringUtils.hasText(effectiveChannel) || MOCK_CHANNEL_NAME.equalsIgnoreCase(effectiveChannel)) {
                throw new IllegalStateException(
                        "生产环境启用 ext-auth-otp 短信通道时禁止使用空或 mock 渠道: " + effectiveChannel
                );
            }
            if (smsProperties != null && smsProperties.getSandbox() != null && smsProperties.getSandbox().isEnabled()) {
                throw new IllegalStateException(
                        "生产环境启用 ext-auth-otp 短信通道时严禁开启 ateng.boot.sms.sandbox.enabled"
                );
            }
            if (!StringUtils.hasText(sms.getTemplateId())) {
                throw new IllegalStateException(
                        "生产环境启用 ext-auth-otp 短信通道时必须配置非空的 ateng.solid.ext.auth-otp.sms.template-id"
                );
            }
        }

        // 5~6. 邮箱通道启用时的 dev-log-only 禁令与 MailTemplate 装配硬校验
        SolidExtAuthOtpProperties.Email email = otpProperties.getEmail();
        if (email.isEnabled()) {
            if (email.isDevLogOnly()) {
                throw new IllegalStateException(
                        "生产环境严禁开启 ateng.solid.ext.auth-otp.email.dev-log-only"
                );
            }
            if (mailTemplateProvider.getIfAvailable() == null) {
                throw new IllegalStateException(
                        "生产环境启用 ext-auth-otp 邮箱通道时必须完成邮件发信配置并装配 MailTemplate"
                );
            }
        }
    }

    private boolean hasStringRedisTemplateBean() {
        ClassLoader classLoader = ExtAuthOtpProdFailFastGuard.class.getClassLoader();
        if (!ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, classLoader)) {
            return false;
        }
        try {
            Class<?> redisTemplateClass = ClassUtils.forName(STRING_REDIS_TEMPLATE_CLASS, classLoader);
            return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(
                    beanFactory, redisTemplateClass, false, false
            ).length > 0;
        } catch (ClassNotFoundException | LinkageError ex) {
            return false;
        }
    }
}
