package io.github.atengk.solid.ext.i18n.runtime.autoconfigure;

import io.github.atengk.boot.i18n.autoconfigure.AtengI18nAutoConfiguration;
import io.github.atengk.boot.i18n.cache.I18nL2CacheStore;
import io.github.atengk.boot.i18n.cache.RedisI18nL2CacheStore;
import io.github.atengk.boot.i18n.properties.I18nProperties;
import io.github.atengk.boot.i18n.spi.I18nMessageLoader;
import io.github.atengk.boot.i18n.spi.I18nScopeResolver;
import io.github.atengk.solid.common.autoconfigure.I18nCommonAutoConfiguration;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.i18n.NoopSolidI18nTranslator;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import io.github.atengk.solid.ext.i18n.runtime.cache.ReadOnlyRedisI18nL2CacheStore;
import io.github.atengk.solid.ext.i18n.runtime.descriptor.SolidI18nExtensionDescriptor;
import io.github.atengk.solid.ext.i18n.runtime.env.ExtI18nEnvironmentPostProcessor;
import io.github.atengk.solid.ext.i18n.runtime.guard.ExtI18nProdFailFastGuard;
import io.github.atengk.solid.ext.i18n.runtime.scope.TenantAwareI18nScopeResolver;
import io.github.atengk.solid.ext.i18n.runtime.translator.DynamicSolidI18nTranslator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtI18nRuntimePreAutoConfiguration} 与 {@link ExtI18nRuntimeAutoConfiguration} 全链路条件装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtI18nRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context -> new ExtI18nEnvironmentPostProcessor()
                    .postProcessEnvironment(context.getEnvironment(), null))
            .withConfiguration(AutoConfigurations.of(
                    ExtI18nRuntimePreAutoConfiguration.class,
                    AtengI18nAutoConfiguration.class,
                    ExtI18nRuntimeAutoConfiguration.class,
                    I18nCommonAutoConfiguration.class
            ));

    @Test
    @DisplayName("默认关闭态零动态国际化 Bean 副作用并回退 NoopSolidI18nTranslator")
    void shouldStayInactiveWhenDisabled() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(SolidExtensionDescriptor.class);
            assertThat(context).doesNotHaveBean(I18nL2CacheStore.class);
            assertThat(context).doesNotHaveBean(I18nScopeResolver.class);
            assertThat(context).doesNotHaveBean(ExtI18nProdFailFastGuard.class);
            assertThat(context).hasSingleBean(SolidI18nTranslator.class);
            assertThat(context.getBean(SolidI18nTranslator.class)).isInstanceOf(NoopSolidI18nTranslator.class);
        });
    }

    @Test
    @DisplayName("启用态且无权威 DB Loader 时自动装配描述符、作用域解析器、只读 L2 适配器、动态翻译口与守卫")
    void shouldAssembleReadOnlyL2ConsumerShellWithoutAuthoritativeLoader() {
        contextRunner
                .withPropertyValues("ateng.solid.ext.i18n.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(SolidExtensionDescriptor.class);
                    SolidExtensionDescriptor descriptor = context.getBean(SolidExtensionDescriptor.class);
                    assertThat(descriptor).isInstanceOf(SolidI18nExtensionDescriptor.class);
                    assertThat(descriptor.getExtensionId()).isEqualTo("i18n");
                    assertThat(descriptor.exposeBeforeLogin()).isTrue();
                    assertThat(descriptor.isTenantPackageGated()).isFalse();
                    assertThat(descriptor.getBeforeLoginMetadata())
                            .containsEntry("defaultLocale", "zh-CN")
                            .containsEntry("languagesPath", "/public/ext/i18n/languages")
                            .containsEntry("bundlePath", "/public/ext/i18n/bundle");

                    assertThat(context.getBean(I18nScopeResolver.class))
                            .isInstanceOf(TenantAwareI18nScopeResolver.class);
                    assertThat(context.getBean(I18nL2CacheStore.class))
                            .isInstanceOf(ReadOnlyRedisI18nL2CacheStore.class);
                    assertThat(context.getBean(SolidI18nTranslator.class))
                            .isInstanceOf(DynamicSolidI18nTranslator.class);
                    assertThat(context.getBean(SolidI18nTranslator.class).isEnabled()).isTrue();
                    assertThat(context).hasSingleBean(ExtI18nProdFailFastGuard.class);

                    I18nProperties bootProps = context.getBean(I18nProperties.class);
                    assertThat(bootProps.getLocaleResolver().getSupportedLocales()).isEmpty();
                });
    }

    @Test
    @DisplayName("存在权威 DB I18nMessageLoader 时应退让使用底座标准读写 RedisI18nL2CacheStore")
    void shouldUseReadWriteRedisL2WhenAuthoritativeLoaderPresent() {
        contextRunner
                .withPropertyValues("ateng.solid.ext.i18n.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean("dbI18nMessageLoader", I18nMessageLoader.class, () -> (scope, locale) -> Collections.emptyMap())
                .run(context -> assertThat(context.getBean(I18nL2CacheStore.class))
                        .isInstanceOf(RedisI18nL2CacheStore.class));
    }

    @Test
    @DisplayName("显式关闭 redis-enabled 时不应注册任何 I18nL2CacheStore")
    void shouldSkipL2CacheWhenRedisDisabled() {
        contextRunner
                .withPropertyValues(
                        "ateng.solid.ext.i18n.enabled=true",
                        "ateng.boot.i18n.cache.redis-enabled=false"
                )
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> assertThat(context).doesNotHaveBean(I18nL2CacheStore.class));
    }
}
