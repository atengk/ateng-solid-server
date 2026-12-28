package io.github.atengk.solid.ext.auth.social.api.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtAuthSocialEnvironmentPostProcessor} 共享社交底座布尔 OR 推导、安全默认值与显式覆写单元测试。
 *
 * @author Ateng
 * @since 2026-12-28
 */
class ExtAuthSocialEnvironmentPostProcessorTest {

    private final ExtAuthSocialEnvironmentPostProcessor processor = new ExtAuthSocialEnvironmentPostProcessor();

    @Test
    @DisplayName("执行顺位应当位于 LOWEST_PRECEDENCE - 19")
    void shouldUseExpectedOrder() {
        assertThat(processor.getOrder()).isEqualTo(Ordered.LOWEST_PRECEDENCE - 19);
    }

    @Test
    @DisplayName("ext-auth-social 与 ext-member 四象限组合应正确推导 ateng.boot.social.enabled 并锁定高危默认关闭")
    void shouldDeriveSocialEnabledAcrossFourQuadrants() {
        assertQuadrant(false, false, false);
        assertQuadrant(true, false, true);
        assertQuadrant(false, true, true);
        assertQuadrant(true, true, true);
    }

    @Test
    @DisplayName("向下兼容 SOLID_SOCIAL_BOOT_ENABLED 并允许高优先级显式覆写")
    void shouldSupportLegacyToggleAndRespectExplicitOverrides() {
        MockEnvironment legacyEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-social.enabled", "false")
                .withProperty("ateng.solid.ext.member.enabled", "false")
                .withProperty("SOLID_SOCIAL_BOOT_ENABLED", "true");
        processor.postProcessEnvironment(legacyEnv, new SpringApplication(Object.class));
        assertThat(legacyEnv.getProperty("ateng.boot.social.enabled", Boolean.class)).isTrue();
        assertThat(legacyEnv.getProperty("ateng.boot.social.controller.enabled", Boolean.class)).isFalse();
        assertThat(legacyEnv.getProperty("ateng.boot.social.session.auto-issue", Boolean.class)).isFalse();

        MockEnvironment overrideEnv = new MockEnvironment();
        overrideEnv.getPropertySources().addFirst(new MapPropertySource("explicitOverride", Map.of(
                "ateng.solid.ext.auth-social.enabled", "true",
                "ateng.boot.social.enabled", "false",
                "ateng.boot.social.controller.enabled", "true",
                "ateng.boot.social.session.auto-issue", "true"
        )));
        processor.postProcessEnvironment(overrideEnv, new SpringApplication(Object.class));
        processor.postProcessEnvironment(overrideEnv, new SpringApplication(Object.class));
        assertThat(overrideEnv.getProperty("ateng.boot.social.enabled", Boolean.class)).isFalse();
        assertThat(overrideEnv.getProperty("ateng.boot.social.controller.enabled", Boolean.class)).isTrue();
        assertThat(overrideEnv.getProperty("ateng.boot.social.session.auto-issue", Boolean.class)).isTrue();
    }

    private void assertQuadrant(boolean authSocialOn, boolean memberOn, boolean expectedBootSocialOn) {
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-social.enabled", String.valueOf(authSocialOn))
                .withProperty("ateng.solid.ext.member.enabled", String.valueOf(memberOn));
        processor.postProcessEnvironment(env, new SpringApplication(Object.class));

        assertThat(env.getProperty("ateng.boot.social.enabled", Boolean.class)).isEqualTo(expectedBootSocialOn);
        assertThat(env.getProperty("ateng.boot.social.controller.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.social.session.auto-issue", Boolean.class)).isFalse();
    }
}
