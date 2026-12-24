package io.github.atengk.solid.ext.message.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtMessageEnvironmentPostProcessor} 多壳多态布尔 OR 开关推导与空静态渠道安全默认值单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class ExtMessageEnvironmentPostProcessorTest {

    private final ExtMessageEnvironmentPostProcessor postProcessor = new ExtMessageEnvironmentPostProcessor();

    @Test
    @DisplayName("双扩展全关且无静态邮件配置时应当推导关闭全部发信底座")
    void shouldDisableAllMessagingFoundationsWhenBothDisabled() {
        MockEnvironment env = new MockEnvironment();
        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("ateng.boot.sms.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.mail.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.notification.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.mail.allow-empty-accounts", Boolean.class)).isNull();
    }

    @Test
    @DisplayName("仅开启 ext-message 时应当开启全部三大发送底座并注入纯 DB 安全默认值")
    void shouldEnableMessagingFoundationsAndInjectSafeDefaultsWhenExtMessageEnabled() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.solid.ext.message.enabled", "true")
                .withProperty("spring.data.redis.host", "redis.example.com");

        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("ateng.boot.sms.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.mail.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.notification.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.observability.health.sms.ignore-when-empty", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.observability.health.mail.ignore-when-empty", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.mail.allow-empty-accounts", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.sms.default-channel")).isEqualTo("load-balance");
        assertThat(env.getProperty("ateng.boot.notification.rate-limit.distributed", Boolean.class)).isTrue();
    }

    @Test
    @DisplayName("存在显式静态邮件账号或 SOLID_SMS_ENABLED=true 时应当保持向下兼容")
    void shouldKeepBackwardCompatibilityWithLegacySmsEnvAndStaticMail() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("SOLID_SMS_ENABLED", "true")
                .withProperty("ateng.boot.mail.host", "smtp.example.com")
                .withProperty("ateng.solid.ext.message.enabled", "false");

        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("ateng.boot.sms.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.mail.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.notification.enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("存在显式高优先级配置时低优先级默认属性源不得覆盖显式值且支持幂等重算")
    void shouldRespectHigherPriorityExplicitOverridesAndBeIdempotent() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("explicitYaml", Map.of(
                "ateng.solid.ext.message.enabled", "true",
                "ateng.boot.sms.default-channel", "aliyun",
                "ateng.boot.notification.rate-limit.distributed", "false"
        )));

        postProcessor.postProcessEnvironment(env, new SpringApplication());
        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("ateng.boot.sms.default-channel")).isEqualTo("aliyun");
        assertThat(env.getProperty("ateng.boot.notification.rate-limit.distributed", Boolean.class)).isFalse();
        assertThat(env.getPropertySources().contains(ExtMessageEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME))
                .isTrue();
    }

    @Test
    @DisplayName("仅开启 ext-member 短信通道时应当对称激活短信底座且不误开邮件或通知底座")
    void shouldEnableSmsFoundationWhenMemberSmsEnabled() {
        MockEnvironment memberOffSmsOn = new MockEnvironment()
                .withProperty("ateng.solid.ext.member.enabled", "false")
                .withProperty("ateng.solid.ext.member.sms.enabled", "true");
        postProcessor.postProcessEnvironment(memberOffSmsOn, new SpringApplication());
        assertThat(memberOffSmsOn.getProperty("ateng.boot.sms.enabled", Boolean.class)).isFalse();

        MockEnvironment memberSmsOnly = new MockEnvironment()
                .withProperty("ateng.solid.ext.member.enabled", "true")
                .withProperty("ateng.solid.ext.member.sms.enabled", "true");
        postProcessor.postProcessEnvironment(memberSmsOnly, new SpringApplication());
        assertThat(memberSmsOnly.getProperty("ateng.boot.sms.enabled", Boolean.class)).isTrue();
        assertThat(memberSmsOnly.getProperty("ateng.boot.mail.enabled", Boolean.class)).isFalse();
        assertThat(memberSmsOnly.getProperty("ateng.boot.notification.enabled", Boolean.class)).isFalse();
    }
}
