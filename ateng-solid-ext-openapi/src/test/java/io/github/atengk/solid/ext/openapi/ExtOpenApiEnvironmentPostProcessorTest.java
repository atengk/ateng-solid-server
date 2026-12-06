package io.github.atengk.solid.ext.openapi;

import io.github.atengk.boot.openapi.env.OpenApiEnvironmentPostProcessor;
import io.github.atengk.solid.ext.openapi.env.ExtOpenApiEnvironmentPostProcessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ExtOpenApiEnvironmentPostProcessor} 单开关收敛联动与生产三重熔断单元测试。
 *
 * @author Ateng
 * @since 2026-12-06
 */
class ExtOpenApiEnvironmentPostProcessorTest {

    private final ExtOpenApiEnvironmentPostProcessor extPostProcessor = new ExtOpenApiEnvironmentPostProcessor();
    private final OpenApiEnvironmentPostProcessor bootPostProcessor = new OpenApiEnvironmentPostProcessor();
    private final SpringApplication dummyApp = new SpringApplication();

    @Test
    @DisplayName("默认缺省或关闭态下应当强置底座与原生 springdoc 全关闭")
    void shouldForceDisableBootAndSpringdocWhenExtDisabled() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");

        extPostProcessor.postProcessEnvironment(env, dummyApp);
        bootPostProcessor.postProcessEnvironment(env, dummyApp);

        assertThat(extPostProcessor.getOrder()).isLessThan(bootPostProcessor.getOrder());
        assertThat(env.getProperty("ateng.boot.openapi.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("springdoc.api-docs.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.satoken.openapi.enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("非 prod 开启态下应当自动补齐 satoken-admin 与白名单默认契约")
    void shouldApplyAlignedDefaultsWhenEnabledInNonProd() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        env.setProperty("ateng.solid.ext.openapi.enabled", "true");
        env.setProperty("ateng.solid.ext.openapi.title", "自定义调试文档");

        extPostProcessor.postProcessEnvironment(env, dummyApp);
        bootPostProcessor.postProcessEnvironment(env, dummyApp);

        assertThat(env.getProperty("ateng.boot.openapi.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.satoken.openapi.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.openapi.satoken.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.openapi.satoken.login-type")).isEqualTo("admin");
        assertThat(env.getProperty("ateng.boot.openapi.satoken.token-name")).isEqualTo("satoken-admin");
        assertThat(env.getProperty("ateng.boot.openapi.satoken.auto-whitelist", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.openapi.guard.mode")).isEqualTo("NONE");
        assertThat(env.getProperty("ateng.boot.openapi.headers.tenant-id", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.openapi.headers.trace-id", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.openapi.title")).isEqualTo("自定义调试文档");
    }

    @ParameterizedTest(name = "prod 变体 [{0}] 强开任意开关均须 Fail-Fast 阻断启动")
    @ValueSource(strings = {"prod", "production", "prod-cn", "prod_k8s"})
    void shouldFailFastWhenAnyDocSwitchEnabledInProdProfiles(String profile) {
        for (String forbiddenKey : new String[]{
                "ateng.solid.ext.openapi.enabled",
                "ateng.boot.openapi.enabled",
                "springdoc.api-docs.enabled",
                "springdoc.swagger-ui.enabled"
        }) {
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles(profile);
            env.setProperty(forbiddenKey, "true");

            assertThatThrownBy(() -> extPostProcessor.postProcessEnvironment(env, dummyApp))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(forbiddenKey);
        }
    }

    @Test
    @DisplayName("prod 环境下全开关为 false 时应当正常放行并维持全关闭")
    void shouldAllowProdWhenAllDocSwitchesLockedFalse() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        env.setProperty("ateng.solid.ext.openapi.enabled", "false");
        env.setProperty("ateng.boot.openapi.enabled", "false");
        env.setProperty("springdoc.api-docs.enabled", "false");
        env.setProperty("springdoc.swagger-ui.enabled", "false");

        extPostProcessor.postProcessEnvironment(env, dummyApp);
        bootPostProcessor.postProcessEnvironment(env, dummyApp);

        assertThat(env.getProperty("ateng.boot.openapi.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("springdoc.api-docs.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isFalse();
    }
}
