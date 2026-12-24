package io.github.atengk.solid.ext.member.auth.guard;

import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.properties.SmsSandboxProperties;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.service.MemberSmsAuthService;
import io.github.atengk.solid.ext.member.auth.store.InMemoryMemberSmsOtpStore;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

/**
 * {@code ext-member-auth} 生产环境启动期 Fail-Fast 安全守卫：
 * 拦截模拟登录双锁死、缺失 Redis 分布式存储（或回落内存实现）以及非合规短信外发配置。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class ExtMemberAuthProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String SMS_TEMPLATE_CLASS =
            "io.github.atengk.boot.sms.template.SmsTemplate";
    private static final String SMS_PROPERTIES_CLASS =
            "io.github.atengk.boot.sms.properties.SmsProperties";

    private final SolidExtMemberProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MemberSmsOtpStore> otpStoreProvider;

    @Override
    public void afterSingletonsInstantiated() {
        if (!properties.isEnabled() || !MemberSmsAuthService.isProdProfileActive(environment)) {
            return;
        }
        assertMockLoginLockedDown();
        assertRedisOtpStoreReady();
        if (properties.getSms().isEnabled()) {
            assertSmsProdCompliant();
        }
    }

    private void assertMockLoginLockedDown() {
        if (properties.isMockLoginEnabled() || properties.isAllowMockInProd()) {
            throw new IllegalStateException(
                    "生产环境严禁开启 C 端模拟登录（ateng.solid.ext.member.mock-login-enabled 与 allow-mock-in-prod 必须同时为 false）"
            );
        }
    }

    private void assertRedisOtpStoreReady() {
        ClassLoader classLoader = ExtMemberAuthProdFailFastGuard.class.getClassLoader();
        if (!ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, classLoader)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-member 时必须装配 StringRedisTemplate，以保障短信频控与分布式防刷安全"
            );
        }
        try {
            Class<?> redisClass = ClassUtils.forName(STRING_REDIS_TEMPLATE_CLASS, classLoader);
            if (beanFactory.getBeanNamesForType(redisClass, false, false).length == 0) {
                throw new IllegalStateException(
                        "生产环境启用 ext-member 时容器内必须存在可用的 StringRedisTemplate Bean"
                );
            }
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException("生产环境加载 StringRedisTemplate 失败", ex);
        }
        MemberSmsOtpStore store = otpStoreProvider != null ? otpStoreProvider.getIfAvailable() : null;
        if (store == null || store instanceof InMemoryMemberSmsOtpStore) {
            throw new IllegalStateException(
                    "生产环境启用 ext-member 时严禁使用 InMemoryMemberSmsOtpStore，必须由 Redis 承载短信验证码存储"
            );
        }
    }

    private void assertSmsProdCompliant() {
        SolidExtMemberProperties.Sms sms = properties.getSms();
        if (sms.isDevLogOnly()) {
            throw new IllegalStateException(
                    "生产环境启用 C 端短信登录时严禁开启 ateng.solid.ext.member.sms.dev-log-only"
            );
        }
        if (!StringUtils.hasText(sms.getTemplateId())) {
            throw new IllegalStateException(
                    "生产环境启用 C 端短信登录时必须配置 ateng.solid.ext.member.sms.template-id"
            );
        }
        ClassLoader classLoader = ExtMemberAuthProdFailFastGuard.class.getClassLoader();
        if (!ClassUtils.isPresent(SMS_TEMPLATE_CLASS, classLoader)) {
            throw new IllegalStateException(
                    "生产环境启用 C 端短信登录时必须引入并装配 ateng-boot-sms（SmsTemplate）"
            );
        }
        try {
            Class<?> smsTemplateClass = ClassUtils.forName(SMS_TEMPLATE_CLASS, classLoader);
            if (beanFactory.getBeanNamesForType(smsTemplateClass, false, false).length == 0) {
                throw new IllegalStateException(
                        "生产环境启用 C 端短信登录时容器内必须存在可用的 SmsTemplate Bean"
                );
            }
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException("生产环境加载 SmsTemplate 失败", ex);
        }

        SmsProperties smsProps = findOptionalSmsProperties(classLoader);
        String effectiveChannel = StringUtils.hasText(sms.getChannel())
                ? sms.getChannel().trim()
                : (smsProps != null ? trimToNull(smsProps.getDefaultChannel()) : null);
        if (!StringUtils.hasText(effectiveChannel) || "mock".equalsIgnoreCase(effectiveChannel)) {
            throw new IllegalStateException(
                    "生产环境启用 C 端短信登录时有效短信渠道不能为空且严禁为 mock"
            );
        }
        if (smsProps != null) {
            if (smsProps.isAllowMockInProd()) {
                throw new IllegalStateException(
                        "生产环境启用 C 端短信登录时 ateng.boot.sms.allow-mock-in-prod 必须为 false"
                );
            }
            SmsSandboxProperties sandbox = smsProps.getSandbox();
            if (sandbox != null && (sandbox.isEnabled() || sandbox.isLogOnly())) {
                throw new IllegalStateException(
                        "生产环境启用 C 端短信登录时 ateng.boot.sms.sandbox.enabled 与 log-only 必须同时为 false"
                );
            }
        }
    }

    private SmsProperties findOptionalSmsProperties(ClassLoader classLoader) {
        if (!ClassUtils.isPresent(SMS_PROPERTIES_CLASS, classLoader)) {
            return null;
        }
        try {
            String[] names = beanFactory.getBeanNamesForType(SmsProperties.class, false, false);
            if (names.length == 0) {
                return null;
            }
            return beanFactory.getBean(names[0], SmsProperties.class);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
