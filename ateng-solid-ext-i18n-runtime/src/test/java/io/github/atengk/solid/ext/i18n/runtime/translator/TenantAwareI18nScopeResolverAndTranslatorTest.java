package io.github.atengk.solid.ext.i18n.runtime.translator;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.i18n.core.DynamicMessageSource;
import io.github.atengk.boot.i18n.properties.I18nProperties;
import io.github.atengk.boot.i18n.spi.I18nMessageLoader;
import io.github.atengk.boot.i18n.template.I18nTemplate;
import io.github.atengk.solid.ext.i18n.runtime.scope.TenantAwareI18nScopeResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link TenantAwareI18nScopeResolver} 与 {@link DynamicSolidI18nTranslator} 作用域优先级合并与翻译契约单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class TenantAwareI18nScopeResolverAndTranslatorTest {

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("作用域解析器对空/空白/平台租户返回 ['0']，普通租户返回 [tenantId, '0']")
    void shouldResolveTenantAwareScopes() {
        TenantAwareI18nScopeResolver resolver = new TenantAwareI18nScopeResolver();

        assertThat(resolver.resolveScopes()).containsExactly("0");

        TenantContextHolder.setTenantId(" ");
        assertThat(resolver.resolveScopes()).containsExactly("0");

        TenantContextHolder.setTenantId("0");
        assertThat(resolver.resolveScopes()).containsExactly("0");

        TenantContextHolder.setTenantId(" 10086 ");
        assertThat(resolver.resolveScopes()).containsExactly("10086", "0");
    }

    @Test
    @DisplayName("动态翻译口应支持租户覆写压在平台基线之上、单键回退及批量过滤防 null")
    void shouldOverridePlatformBaselineAndTranslateBatchSafely() {
        I18nMessageLoader loader = (scope, locale) -> {
            if (!Locale.US.equals(locale)) {
                return Map.of();
            }
            if ("0".equals(scope)) {
                return Map.of(
                        "menu.10.title", "System",
                        "dict.sys_user_gender.0", "Male"
                );
            }
            if ("200".equals(scope)) {
                return Map.of(
                        "menu.10.title", "Tenant Console",
                        "ui.custom.blank", "   "
                );
            }
            return Map.of();
        };

        I18nProperties props = new I18nProperties();
        props.setDefaultScope("0");
        props.setDefaultLocale(Locale.SIMPLIFIED_CHINESE);

        DynamicMessageSource messageSource = new DynamicMessageSource(
                loader,
                new TenantAwareI18nScopeResolver(),
                props
        );
        DynamicSolidI18nTranslator translator = new DynamicSolidI18nTranslator(new I18nTemplate(messageSource, props));

        assertThat(translator.isEnabled()).isTrue();
        assertThat(translator.translate(" ", "原文")).isEqualTo("原文");
        assertThat(translator.translate(null, "原文", Locale.US)).isEqualTo("原文");
        assertThat(translator.translate("menu.10.title", "系统管理", Locale.US)).isEqualTo("System");
        assertThat(translator.translate("missing.key", "默认", Locale.US)).isEqualTo("默认");
        assertThat(translator.translateBatch(null, Locale.US)).isNotNull().isEmpty();
        assertThat(translator.translateBatch(List.of(), Locale.US)).isNotNull().isEmpty();

        TenantContextHolder.runWithTenant("200", () -> {
            assertThat(translator.translate("menu.10.title", "系统管理", Locale.US)).isEqualTo("Tenant Console");
            assertThat(translator.translate("dict.sys_user_gender.0", "男", Locale.US)).isEqualTo("Male");
            assertThat(translator.translateBatch(
                    List.of("menu.10.title", "dict.sys_user_gender.0", "ui.custom.blank", "missing.key"),
                    Locale.US
            ))
                    .hasSize(2)
                    .containsEntry("menu.10.title", "Tenant Console")
                    .containsEntry("dict.sys_user_gender.0", "Male");
        });
    }
}
