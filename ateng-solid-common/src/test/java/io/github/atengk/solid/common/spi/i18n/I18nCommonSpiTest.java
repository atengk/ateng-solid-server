package io.github.atengk.solid.common.spi.i18n;

import io.github.atengk.solid.common.autoconfigure.I18nCommonAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-common} 动态翻译口 SPI 契约与默认 {@code Noop} 降级装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class I18nCommonSpiTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(I18nCommonAutoConfiguration.class));

    @Test
    @DisplayName("未注册自定义实现时默认装配 NoopSolidI18nTranslator，原样回退且批量返回空集合")
    void shouldProvideNoopI18nTranslatorByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(SolidI18nTranslator.class);
            SolidI18nTranslator translator = context.getBean(SolidI18nTranslator.class);
            assertThat(translator).isInstanceOf(NoopSolidI18nTranslator.class);
            assertThat(translator.isEnabled()).isFalse();
            assertThat(translator.translate("menu.10.title", "系统管理")).isEqualTo("系统管理");
            assertThat(translator.translate("menu.10.title", "系统管理", Locale.US)).isEqualTo("系统管理");
            assertThat(translator.translate("menu.10.title", null)).isNull();
            assertThat(translator.translateBatch(List.of("menu.10.title"))).isNotNull().isEmpty();
            assertThat(translator.translateBatch(null, Locale.US)).isNotNull().isEmpty();
        });
    }

    @Test
    @DisplayName("存在自定义 SolidI18nTranslator Bean 时默认 Noop 实现自动让位")
    void shouldYieldToCustomTranslatorBean() {
        contextRunner
                .withBean("customSolidI18nTranslator", SolidI18nTranslator.class, () -> new SolidI18nTranslator() {
                    @Override
                    public boolean isEnabled() {
                        return true;
                    }

                    @Override
                    public String translate(String key, String defaultMessage) {
                        return "menu.10.title".equals(key) ? "System" : defaultMessage;
                    }

                    @Override
                    public String translate(String key, String defaultMessage, Locale locale) {
                        return Locale.US.equals(locale) && "menu.10.title".equals(key) ? "System" : defaultMessage;
                    }

                    @Override
                    public Map<String, String> translateBatch(Collection<String> keys) {
                        return Map.of("menu.10.title", "System");
                    }

                    @Override
                    public Map<String, String> translateBatch(Collection<String> keys, Locale locale) {
                        return Locale.US.equals(locale) ? Map.of("menu.10.title", "System") : Map.of();
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(SolidI18nTranslator.class);
                    SolidI18nTranslator translator = context.getBean(SolidI18nTranslator.class);
                    assertThat(translator).isNotInstanceOf(NoopSolidI18nTranslator.class);
                    assertThat(translator.isEnabled()).isTrue();
                    assertThat(translator.translate("menu.10.title", "系统管理")).isEqualTo("System");
                    assertThat(translator.translate("menu.10.title", "系统管理", Locale.US)).isEqualTo("System");
                    assertThat(translator.translateBatch(List.of("menu.10.title")))
                            .containsEntry("menu.10.title", "System");
                });
    }

    @Test
    @DisplayName("SolidI18nTranslator 接口默认 isEnabled() 应返回 false")
    void shouldDefaultIsEnabledToFalse() {
        SolidI18nTranslator minimal = new SolidI18nTranslator() {
            @Override
            public String translate(String key, String defaultMessage) {
                return defaultMessage;
            }

            @Override
            public String translate(String key, String defaultMessage, Locale locale) {
                return defaultMessage;
            }

            @Override
            public Map<String, String> translateBatch(Collection<String> keys) {
                return Map.of();
            }

            @Override
            public Map<String, String> translateBatch(Collection<String> keys, Locale locale) {
                return Map.of();
            }
        };
        assertThat(minimal.isEnabled()).isFalse();
    }
}
