package io.github.atengk.solid.ext.auth.otp.guard;

import io.github.atengk.boot.mail.template.MailTemplate;
import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import io.github.atengk.solid.ext.auth.otp.store.InMemoryOtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ExtAuthOtpProdFailFastGuard} 生产启动期 6 项 Fail-Fast 硬阻断守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class ExtAuthOtpProdFailFastGuardTest {

    @Test
    @DisplayName("非生产或扩展关闭态放行，生产完整合规配置放行")
    void shouldPassWhenDisabledOrNonProdOrProdFullyConfigured() {
        SolidExtAuthOtpProperties disabledProps = new SolidExtAuthOtpProperties();
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThatCode(() -> createGuard(disabledProps, prodEnv, false, false, null, false).validate())
                .doesNotThrowAnyException();

        SolidExtAuthOtpProperties enabledProps = fullProdCompliantProps();
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> createGuard(enabledProps, devEnv, false, false, null, false).validate())
                .doesNotThrowAnyException();

        SmsProperties smsProps = new SmsProperties();
        smsProps.setDefaultChannel("aliyun");
        assertThatCode(() -> createGuard(enabledProps, prodEnv, true, true, smsProps, true).validate())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("prod 及其变体 Profile 下命中 6 项熔断条件任一项必须抛出 IllegalStateException")
    void shouldFailFastOnAll6ProdViolations() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod-cn");

        // 1. 缺失 StringRedisTemplate
        SolidExtAuthOtpProperties p1 = fullProdCompliantProps();
        SmsProperties validSmsProps = new SmsProperties();
        validSmsProps.setDefaultChannel("aliyun");
        assertThatThrownBy(() -> createGuard(p1, prodEnv, false, true, validSmsProps, true).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        // 2. 开启短信但缺失 SmsTemplate
        SolidExtAuthOtpProperties p2 = fullProdCompliantProps();
        assertThatThrownBy(() -> createGuard(p2, prodEnv, true, false, validSmsProps, true).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SmsTemplate");

        // 3. 开启短信但生效渠道为 mock 或空白（含未覆盖时回落 SmsProperties.defaultChannel=mock 与显式 mock）
        SolidExtAuthOtpProperties p3 = fullProdCompliantProps();
        p3.getSms().setChannel(null);
        SmsProperties mockSmsProps = new SmsProperties();
        mockSmsProps.setDefaultChannel("mock");
        assertThatThrownBy(() -> createGuard(p3, prodEnv, true, true, mockSmsProps, true).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mock");

        SolidExtAuthOtpProperties p3ExplicitMock = fullProdCompliantProps();
        p3ExplicitMock.getSms().setChannel("mock");
        assertThatThrownBy(() -> createGuard(p3ExplicitMock, prodEnv, true, true, validSmsProps, true).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mock");

        // 4a. 开启短信且开启 sandbox
        SolidExtAuthOtpProperties p4a = fullProdCompliantProps();
        SmsProperties sandboxSmsProps = new SmsProperties();
        sandboxSmsProps.setDefaultChannel("aliyun");
        sandboxSmsProps.getSandbox().setEnabled(true);
        assertThatThrownBy(() -> createGuard(p4a, prodEnv, true, true, sandboxSmsProps, true).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sandbox");

        // 4b. 开启短信且缺失 template-id
        SolidExtAuthOtpProperties p4b = fullProdCompliantProps();
        p4b.getSms().setTemplateId("  ");
        assertThatThrownBy(() -> createGuard(p4b, prodEnv, true, true, validSmsProps, true).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("template-id");

        // 5. 开启邮箱且开启 dev-log-only
        SolidExtAuthOtpProperties p5 = fullProdCompliantProps();
        p5.getEmail().setDevLogOnly(true);
        assertThatThrownBy(() -> createGuard(p5, prodEnv, true, true, validSmsProps, true).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dev-log-only");

        // 6. 开启邮箱但缺失 MailTemplate
        SolidExtAuthOtpProperties p6 = fullProdCompliantProps();
        assertThatThrownBy(() -> createGuard(p6, prodEnv, true, true, validSmsProps, false).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MailTemplate");

        // 7. 即使存在 StringRedisTemplate，若实际装配了 InMemoryOtpCodeStore 也必须阻断启动
        assertThatThrownBy(() -> createGuard(
                fullProdCompliantProps(),
                prodEnv,
                true,
                true,
                validSmsProps,
                true,
                new InMemoryOtpCodeStore()
        ).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("InMemoryOtpCodeStore");
    }

    private static SolidExtAuthOtpProperties fullProdCompliantProps() {
        SolidExtAuthOtpProperties props = new SolidExtAuthOtpProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(true);
        props.getSms().setChannel("aliyun");
        props.getSms().setTemplateId("SMS_PROD_LOGIN");
        props.getEmail().setEnabled(true);
        props.getEmail().setDevLogOnly(false);
        return props;
    }

    private static ExtAuthOtpProdFailFastGuard createGuard(
            SolidExtAuthOtpProperties otpProps,
            MockEnvironment env,
            boolean withRedis,
            boolean withSmsTemplate,
            SmsProperties smsProperties,
            boolean withMailTemplate
    ) {
        return createGuard(otpProps, env, withRedis, withSmsTemplate, smsProperties, withMailTemplate, null);
    }

    @SuppressWarnings("unchecked")
    private static ExtAuthOtpProdFailFastGuard createGuard(
            SolidExtAuthOtpProperties otpProps,
            MockEnvironment env,
            boolean withRedis,
            boolean withSmsTemplate,
            SmsProperties smsProperties,
            boolean withMailTemplate,
            OtpCodeStore otpCodeStore
    ) {
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        if (withRedis) {
            beanFactory.registerSingleton("stringRedisTemplate", mock(StringRedisTemplate.class));
        }
        if (otpCodeStore != null) {
            beanFactory.registerSingleton("otpCodeStore", otpCodeStore);
        }
        ObjectProvider<SmsTemplate> smsTemplateProvider = mock(ObjectProvider.class);
        if (withSmsTemplate) {
            when(smsTemplateProvider.getIfAvailable()).thenReturn(mock(SmsTemplate.class));
        }
        ObjectProvider<SmsProperties> smsPropsProvider = mock(ObjectProvider.class);
        when(smsPropsProvider.getIfAvailable()).thenReturn(smsProperties);

        ObjectProvider<MailTemplate> mailTemplateProvider = mock(ObjectProvider.class);
        if (withMailTemplate) {
            when(mailTemplateProvider.getIfAvailable()).thenReturn(mock(MailTemplate.class));
        }
        return new ExtAuthOtpProdFailFastGuard(
                otpProps, env, beanFactory, smsTemplateProvider, smsPropsProvider, mailTemplateProvider
        );
    }
}
