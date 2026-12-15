package io.github.atengk.solid.ext.auditdiff.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtAuditDiffEnvironmentPostProcessor} 单开关联动推导与显式覆写优先单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtAuditDiffEnvironmentPostProcessorTest {

    private final ExtAuditDiffEnvironmentPostProcessor postProcessor = new ExtAuditDiffEnvironmentPostProcessor();

    @Test
    @DisplayName("默认或关闭态时应当显式推导 ateng.boot.audit-diff.enabled=false 以阻断底座默认开启装配")
    void shouldExplicitlyDisableBootAuditDiffWhenExtDisabled() {
        MockEnvironment defaultEnv = new MockEnvironment();
        postProcessor.postProcessEnvironment(defaultEnv, new SpringApplication());
        assertThat(defaultEnv.getProperty("ateng.boot.audit-diff.enabled", Boolean.class)).isFalse();
        assertThat(defaultEnv.getProperty("ateng.boot.audit-diff.dispatch.async", Boolean.class)).isNull();

        MockEnvironment disabledEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.audit-diff.enabled", "false");
        postProcessor.postProcessEnvironment(disabledEnv, new SpringApplication());
        assertThat(disabledEnv.getProperty("ateng.boot.audit-diff.enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("开启态时应当同步激活底座引擎并注入异步提交后触发、未改不记与默认截断护栏")
    void shouldEnableBootAuditDiffAndInjectBaselineDefaultsWhenExtEnabled() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.solid.ext.audit-diff.enabled", "true");
        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("ateng.boot.audit-diff.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.audit-diff.dispatch.after-commit", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.audit-diff.dispatch.async", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.audit-diff.record-when-unchanged", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.audit-diff.max-value-length", Integer.class)).isEqualTo(2048);
        assertThat(env.getProperty("ateng.boot.audit-diff.max-diff-items", Integer.class)).isEqualTo(200);
    }

    @Test
    @DisplayName("高优先级显式配置不得被低优先级默认属性源覆盖且支持幂等重算")
    void shouldRespectExplicitOverridesAndBeIdempotent() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("explicitConfig", Map.of(
                "ateng.solid.ext.audit-diff.enabled", "true",
                "ateng.boot.audit-diff.dispatch.async", "false",
                "ateng.boot.audit-diff.max-value-length", "4096"
        )));

        postProcessor.postProcessEnvironment(env, new SpringApplication());
        postProcessor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("ateng.boot.audit-diff.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.audit-diff.dispatch.async", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.audit-diff.max-value-length", Integer.class)).isEqualTo(4096);
        assertThat(env.getPropertySources().contains(ExtAuditDiffEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME))
                .isTrue();
    }
}
