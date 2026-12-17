package io.github.atengk.solid.ext.i18n.runtime.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtI18nEnvironmentPostProcessor} 单开关联动、Redis 命名空间隔离与显式配置优先单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtI18nEnvironmentPostProcessorTest {

    private final ExtI18nEnvironmentPostProcessor postProcessor = new ExtI18nEnvironmentPostProcessor();

    @Test
    @DisplayName("默认关闭态应显式推导 ateng.boot.i18n.enabled=false 与默认 Redis 命名空间且不设置 supported-locales")
    void shouldDefaultToDisabledAndIsolatedRedisNamespace() {
        MockEnvironment environment = new MockEnvironment();

        postProcessor.postProcessEnvironment(environment, null);

        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_ENABLED_KEY)).isEqualTo("false");
        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_DEFAULT_SCOPE_KEY)).isEqualTo("0");
        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_DEFAULT_LOCALE_KEY)).isEqualTo("zh-CN");
        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_REDIS_KEY_PREFIX_KEY))
                .isEqualTo("solid:i18n:");
        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_CLUSTER_TOPIC_KEY))
                .isEqualTo("solid:i18n:cache:invalidate");
        assertThat(environment.containsProperty("ateng.boot.i18n.locale-resolver.supported-locales")).isFalse();
    }

    @Test
    @DisplayName("启用态应联动开启底座并归一化自定义默认语种与无尾冒号 Redis 前缀")
    void shouldLinkEnabledFlagAndNormalizeLocaleAndRedisPrefix() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty(ExtI18nEnvironmentPostProcessor.EXT_I18N_ENABLED_KEY, "true")
                .withProperty(ExtI18nEnvironmentPostProcessor.EXT_I18N_DEFAULT_LOCALE_KEY, "en_US")
                .withProperty("SOLID_REDIS_KEY_PREFIX", "acme-prod");

        postProcessor.postProcessEnvironment(environment, null);

        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_ENABLED_KEY)).isEqualTo("true");
        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_DEFAULT_LOCALE_KEY)).isEqualTo("en-US");
        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_REDIS_KEY_PREFIX_KEY))
                .isEqualTo("acme-prod:i18n:");
        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_CLUSTER_TOPIC_KEY))
                .isEqualTo("acme-prod:i18n:cache:invalidate");
    }

    @Test
    @DisplayName("优先读取 ateng.boot.redis.key-prefix 并确保显式覆盖优先级高于低优先级推导属性源且支持幂等重入")
    void shouldRespectExplicitOverridesAndBeIdempotent() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty(ExtI18nEnvironmentPostProcessor.EXT_I18N_ENABLED_KEY, "true")
                .withProperty("ateng.boot.redis.key-prefix", "tenant-cluster:")
                .withProperty("SOLID_REDIS_KEY_PREFIX", "ignored-env:")
                .withProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_CLUSTER_TOPIC_KEY, "custom:topic");

        postProcessor.postProcessEnvironment(environment, null);
        postProcessor.postProcessEnvironment(environment, null);

        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_REDIS_KEY_PREFIX_KEY))
                .isEqualTo("tenant-cluster:i18n:");
        assertThat(environment.getProperty(ExtI18nEnvironmentPostProcessor.BOOT_I18N_CLUSTER_TOPIC_KEY))
                .isEqualTo("custom:topic");
        assertThat(environment.getPropertySources().contains(ExtI18nEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME))
                .isTrue();
    }
}
