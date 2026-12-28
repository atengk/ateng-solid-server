package io.github.atengk.solid.ext.member.api.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtMemberEnvironmentPostProcessor} 微信点分前缀安全默认值与三方对称短信底座推导单元测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class ExtMemberEnvironmentPostProcessorTest {

    private final ExtMemberEnvironmentPostProcessor processor = new ExtMemberEnvironmentPostProcessor();

    @Test
    @DisplayName("执行顺位应当紧随 ExtMessageEnvironmentPostProcessor (-19) 之后")
    void shouldRunRightAfterExtMessageProcessor() {
        assertThat(processor.getOrder()).isEqualTo(Ordered.LOWEST_PRECEDENCE - 18);
    }

    @Test
    @DisplayName("关闭 ext-member 时必须显式写入 ateng.boot.wechat.mp.enabled=false 压制 matchIfMissing=true")
    void shouldSuppressWechatAutoConfigWhenMemberDisabled() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.solid.ext.member.enabled", "false")
                .withProperty("ateng.solid.ext.member.sms.enabled", "true");

        processor.postProcessEnvironment(env, new SpringApplication(Object.class));

        assertThat(env.getProperty("ateng.boot.wechat.mp.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.wechat.mp.fallback-to-default", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.wechat.mp.token.key-prefix")).isEqualTo("solid:wechat:mp:");
        assertThat(env.getProperty("ateng.boot.sms.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.mail.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.notification.enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("开启 ext-member 及短信通道时应当同步开启微信与短信底座并拼接自定义 Redis 前缀")
    void shouldEnableWechatAndSmsAndRespectCustomRedisPrefix() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.solid.ext.member.enabled", "true")
                .withProperty("ateng.solid.ext.member.sms.enabled", "true")
                .withProperty("SOLID_REDIS_KEY_PREFIX", "staging");

        processor.postProcessEnvironment(env, new SpringApplication(Object.class));

        assertThat(env.getProperty("ateng.boot.wechat.mp.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.wechat.mp.fallback-to-default", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.wechat.mp.token.key-prefix")).isEqualTo("staging:wechat:mp:");
        assertThat(env.getProperty("ateng.boot.sms.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.mail.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.notification.enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("紧随 ext-message 运行时必须保留其写入的健康豁免与空账号放行默认键，同时保留高优先级显式覆写")
    void shouldPreserveExtMessageDefaultsAndRespectExplicitOverrides() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("explicitYaml", Map.of(
                "ateng.solid.ext.member.enabled", "true",
                "ateng.solid.ext.member.sms.enabled", "false",
                "ateng.solid.ext.message.enabled", "true",
                "ateng.boot.wechat.mp.token.key-prefix", "custom:mp:"
        )));

        Map<String, Object> existingMsgDefaults = new LinkedHashMap<>();
        existingMsgDefaults.put("ateng.boot.sms.enabled", true);
        existingMsgDefaults.put("ateng.boot.mail.enabled", true);
        existingMsgDefaults.put("ateng.boot.notification.enabled", true);
        existingMsgDefaults.put("ateng.boot.observability.health.sms.ignore-when-empty", true);
        existingMsgDefaults.put("ateng.boot.mail.allow-empty-accounts", true);
        existingMsgDefaults.put("ateng.boot.sms.default-channel", "load-balance");
        env.getPropertySources().addLast(new MapPropertySource(
                ExtMemberEnvironmentPostProcessor.SHARED_MESSAGING_DEFAULTS_PROPERTY_SOURCE_NAME,
                existingMsgDefaults
        ));

        processor.postProcessEnvironment(env, new SpringApplication(Object.class));
        processor.postProcessEnvironment(env, new SpringApplication(Object.class));

        assertThat(env.getProperty("ateng.boot.wechat.mp.token.key-prefix")).isEqualTo("custom:mp:");
        assertThat(env.getProperty("ateng.boot.sms.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.mail.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.notification.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.observability.health.sms.ignore-when-empty", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.mail.allow-empty-accounts", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.sms.default-channel")).isEqualTo("load-balance");
    }

    @Test
    @DisplayName("ext-member 与 ext-auth-social 四象限组合应正确推导 ateng.boot.social.enabled 并尊重显式覆写")
    void shouldDeriveSharedSocialDefaultsAcrossFourQuadrants() {
        assertSocialQuadrant(false, false, false);
        assertSocialQuadrant(true, false, true);
        assertSocialQuadrant(false, true, true);
        assertSocialQuadrant(true, true, true);

        MockEnvironment legacyEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.member.enabled", "false")
                .withProperty("ateng.solid.ext.auth-social.enabled", "false")
                .withProperty("SOLID_SOCIAL_BOOT_ENABLED", "true");
        processor.postProcessEnvironment(legacyEnv, new SpringApplication(Object.class));
        assertThat(legacyEnv.getProperty("ateng.boot.social.enabled", Boolean.class)).isTrue();
        assertThat(legacyEnv.getProperty("ateng.boot.social.controller.enabled", Boolean.class)).isFalse();
        assertThat(legacyEnv.getProperty("ateng.boot.social.session.auto-issue", Boolean.class)).isFalse();

        MockEnvironment overrideEnv = new MockEnvironment();
        overrideEnv.getPropertySources().addFirst(new MapPropertySource("explicitSocialOverride", Map.of(
                "ateng.solid.ext.member.enabled", "true",
                "ateng.boot.social.enabled", "false",
                "ateng.boot.social.controller.enabled", "true",
                "ateng.boot.social.session.auto-issue", "true"
        )));
        processor.postProcessEnvironment(overrideEnv, new SpringApplication(Object.class));
        assertThat(overrideEnv.getProperty("ateng.boot.social.enabled", Boolean.class)).isFalse();
        assertThat(overrideEnv.getProperty("ateng.boot.social.controller.enabled", Boolean.class)).isTrue();
        assertThat(overrideEnv.getProperty("ateng.boot.social.session.auto-issue", Boolean.class)).isTrue();
    }

    private void assertSocialQuadrant(boolean memberOn, boolean authSocialOn, boolean expectedSocialOn) {
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.solid.ext.member.enabled", String.valueOf(memberOn))
                .withProperty("ateng.solid.ext.auth-social.enabled", String.valueOf(authSocialOn));
        processor.postProcessEnvironment(env, new SpringApplication(Object.class));
        assertThat(env.getProperty("ateng.boot.social.enabled", Boolean.class)).isEqualTo(expectedSocialOn);
        assertThat(env.getProperty("ateng.boot.social.controller.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.social.session.auto-issue", Boolean.class)).isFalse();
    }
}
