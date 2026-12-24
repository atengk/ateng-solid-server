package io.github.atengk.solid.ext.auth.otp.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtAuthOtpEnvironmentPostProcessor} 共享短信/邮件/通知底座开关幂等推导与向下兼容单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class ExtAuthOtpEnvironmentPostProcessorTest {

    private final ExtAuthOtpEnvironmentPostProcessor processor = new ExtAuthOtpEnvironmentPostProcessor();

    @Test
    @DisplayName("应当在全关、单开 OTP 子通道、兼容 SOLID_SMS_ENABLED、仅开 message 与静态邮件场景下准确幂等推导")
    void shouldDeriveSharedMessagingDefaultsAccuratelyAndIdempotently() {
        // 1. 全关态
        MockEnvironment allOff = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-otp.enabled", "false")
                .withProperty("ateng.solid.ext.auth-otp.sms.enabled", "false")
                .withProperty("ateng.solid.ext.auth-otp.email.enabled", "false")
                .withProperty("ateng.solid.ext.message.enabled", "false");
        processor.postProcessEnvironment(allOff, new SpringApplication(Object.class));
        assertDerivedStates(allOff, false, false, false);

        // 2. 总开关关闭时，即使子通道曾留有 true 也不得激活短信或邮件底座
        MockEnvironment masterOffChildrenOn = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-otp.enabled", "false")
                .withProperty("ateng.solid.ext.auth-otp.sms.enabled", "true")
                .withProperty("ateng.solid.ext.auth-otp.email.enabled", "true");
        processor.postProcessEnvironment(masterOffChildrenOn, new SpringApplication(Object.class));
        assertDerivedStates(masterOffChildrenOn, false, false, false);

        // 3. 仅开 OTP 短信通道
        MockEnvironment otpSmsOnly = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-otp.enabled", "true")
                .withProperty("ateng.solid.ext.auth-otp.sms.enabled", "true")
                .withProperty("ateng.solid.ext.auth-otp.email.enabled", "false");
        processor.postProcessEnvironment(otpSmsOnly, new SpringApplication(Object.class));
        assertDerivedStates(otpSmsOnly, true, false, false);

        // 4. 仅开 OTP 邮箱通道
        MockEnvironment otpEmailOnly = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-otp.enabled", "true")
                .withProperty("ateng.solid.ext.auth-otp.sms.enabled", "false")
                .withProperty("ateng.solid.ext.auth-otp.email.enabled", "true");
        processor.postProcessEnvironment(otpEmailOnly, new SpringApplication(Object.class));
        assertDerivedStates(otpEmailOnly, false, true, false);

        // 5. 向下兼容旧版 SOLID_SMS_ENABLED=true
        MockEnvironment legacySmsEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-otp.enabled", "false")
                .withProperty("SOLID_SMS_ENABLED", "true");
        processor.postProcessEnvironment(legacySmsEnv, new SpringApplication(Object.class));
        assertDerivedStates(legacySmsEnv, true, false, false);

        // 6. 仅开消息中心扩展（三底座均激活）
        MockEnvironment messageOnly = new MockEnvironment()
                .withProperty("ateng.solid.ext.message.enabled", "true");
        processor.postProcessEnvironment(messageOnly, new SpringApplication(Object.class));
        assertDerivedStates(messageOnly, true, true, true);

        // 6b. 仅开 ext-member 短信登录通道（仅激活短信底座，总开关关闭时不得激活）
        MockEnvironment memberOffSmsOn = new MockEnvironment()
                .withProperty("ateng.solid.ext.member.enabled", "false")
                .withProperty("ateng.solid.ext.member.sms.enabled", "true");
        processor.postProcessEnvironment(memberOffSmsOn, new SpringApplication(Object.class));
        assertDerivedStates(memberOffSmsOn, false, false, false);

        MockEnvironment memberSmsOnly = new MockEnvironment()
                .withProperty("ateng.solid.ext.member.enabled", "true")
                .withProperty("ateng.solid.ext.member.sms.enabled", "true");
        processor.postProcessEnvironment(memberSmsOnly, new SpringApplication(Object.class));
        assertDerivedStates(memberSmsOnly, true, false, false);

        // 7. 幂等重算与高优先级显式覆写优先于 addLast 默认属性源
        MockEnvironment explicitOverride = new MockEnvironment();
        explicitOverride.getPropertySources().addFirst(new MapPropertySource("explicitOverride", Map.of(
                "ateng.solid.ext.auth-otp.enabled", "true",
                "ateng.solid.ext.auth-otp.sms.enabled", "true",
                "ateng.solid.ext.message.enabled", "true",
                "ateng.boot.sms.enabled", "false"
        )));
        processor.postProcessEnvironment(explicitOverride, new SpringApplication(Object.class));
        processor.postProcessEnvironment(explicitOverride, new SpringApplication(Object.class));
        assertThat(explicitOverride.getPropertySources().contains(
                ExtAuthOtpEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME)).isTrue();
        assertThat(explicitOverride.getProperty("ateng.boot.sms.enabled", Boolean.class)).isFalse();
        assertThat(explicitOverride.getProperty("ateng.boot.mail.enabled", Boolean.class)).isTrue();
        assertThat(explicitOverride.getProperty("ateng.boot.notification.enabled", Boolean.class)).isTrue();
    }

    @Test
    @DisplayName("静态邮件主机或多账号配置仅在存在非空配置时激活 mail.enabled，空白占位不得误触发")
    void shouldDetectStaticMailConfigurationWithoutFalsePositiveOnBlankPlaceholders() {
        MockEnvironment blankPlaceholders = new MockEnvironment()
                .withProperty("ateng.boot.mail.host", "   ")
                .withProperty("spring.mail.host", "")
                .withProperty("ateng.boot.mail.accounts.otp.host", "");
        processor.postProcessEnvironment(blankPlaceholders, new SpringApplication(Object.class));
        assertDerivedStates(blankPlaceholders, false, false, false);

        MockEnvironment bootMailHost = new MockEnvironment()
                .withProperty("ateng.boot.mail.host", "smtp.example.com");
        processor.postProcessEnvironment(bootMailHost, new SpringApplication(Object.class));
        assertDerivedStates(bootMailHost, false, true, false);

        MockEnvironment springMailHost = new MockEnvironment()
                .withProperty("spring.mail.host", "smtp.spring.example.com");
        processor.postProcessEnvironment(springMailHost, new SpringApplication(Object.class));
        assertDerivedStates(springMailHost, false, true, false);

        MockEnvironment accountHost = new MockEnvironment()
                .withProperty("ateng.boot.mail.accounts.otp.host", "smtp.account.example.com");
        processor.postProcessEnvironment(accountHost, new SpringApplication(Object.class));
        assertDerivedStates(accountHost, false, true, false);
    }

    private static void assertDerivedStates(
            MockEnvironment env,
            boolean expectedSms,
            boolean expectedMail,
            boolean expectedNotification
    ) {
        assertThat(env.getProperty("ateng.boot.sms.enabled", Boolean.class)).isEqualTo(expectedSms);
        assertThat(env.getProperty("ateng.boot.mail.enabled", Boolean.class)).isEqualTo(expectedMail);
        assertThat(env.getProperty("ateng.boot.notification.enabled", Boolean.class)).isEqualTo(expectedNotification);
    }
}
