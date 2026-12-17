package io.github.atengk.solid.ext.i18n.support;

import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageCategory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link I18nLocaleSupport} 与 {@link I18nMessageCategory} 归一化、回退协商、强 ETag 与命名空间前缀单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class I18nLocaleSupportTest {

    @Test
    @DisplayName("I18nMessageCategory 严禁实现 IBaseEnum 且应严格校验 5 类前缀约束")
    void shouldEnforceOrthogonalCategoryAndNamespacePrefixes() {
        assertThat(IBaseEnum.class.isAssignableFrom(I18nMessageCategory.class)).isFalse();

        assertThat(I18nMessageCategory.UI.matchesKeyPrefix("ui.login.title")).isTrue();
        assertThat(I18nMessageCategory.UI.matchesKeyPrefix("error.400")).isFalse();
        assertThat(I18nMessageCategory.UI.matchesKeyPrefix("menu.1000.title")).isFalse();
        assertThat(I18nMessageCategory.UI.matchesKeyPrefix("dict.sys_yes_no.Y")).isFalse();
        assertThat(I18nMessageCategory.UI.matchesKeyPrefix("enum.CommonStatusEnum.NORMAL")).isFalse();

        assertThat(I18nMessageCategory.ERROR.matchesKeyPrefix("error.125001")).isTrue();
        assertThat(I18nMessageCategory.MENU.matchesKeyPrefix("menu.64000.title")).isTrue();
        assertThat(I18nMessageCategory.DICT.matchesKeyPrefix("dict.sys_user_gender.0")).isTrue();
        assertThat(I18nMessageCategory.ENUM.matchesKeyPrefix("enum.DataScopeType.ALL")).isTrue();
        assertThat(I18nMessageCategory.ERROR.matchesKeyPrefix("ui.login.title")).isFalse();
    }

    @Test
    @DisplayName("BCP-47 严格归一化应规范合法标签并拦截非法格式抛出 125002")
    void shouldNormalizeValidTagsAndRejectInvalidTags() {
        assertThat(I18nLocaleSupport.normalizeStrict("zh_cn")).isEqualTo("zh-CN");
        assertThat(I18nLocaleSupport.normalizeStrict(" en-us ")).isEqualTo("en-US");
        assertThat(I18nLocaleSupport.normalizeStrict("ja-jp")).isEqualTo("ja-JP");

        for (String bad : List.of("", "   ", "*", "123", "zh-CN-invalid-extra-long-tag-value-here", "bad!tag")) {
            assertThatThrownBy(() -> I18nLocaleSupport.normalizeStrict(bad))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtI18nResultCode.INVALID_LOCALE_CODE.getCode());
        }
    }

    @Test
    @DisplayName("语种协商回退链应遵循 精确命中 -> 同语族主语言前缀 -> 平台默认语种")
    void shouldNegotiateLocaleWithThreeStageFallback() {
        ExtI18nLanguage zh = lang("zh-CN", 1);
        ExtI18nLanguage en = lang("en-US", 0);
        List<ExtI18nLanguage> enabled = List.of(zh, en);

        assertThat(I18nLocaleSupport.negotiateLocale(List.of("en-US"), enabled, "zh-CN")).isEqualTo("en-US");
        assertThat(I18nLocaleSupport.negotiateLocale(List.of("en-GB"), enabled, "zh-CN")).isEqualTo("en-US");
        assertThat(I18nLocaleSupport.negotiateLocale(List.of("zh-Hans"), enabled, "en-US")).isEqualTo("zh-CN");
        assertThat(I18nLocaleSupport.negotiateLocale(List.of("fr-FR"), enabled, "en-US")).isEqualTo("zh-CN");

        List<String> candidates = I18nLocaleSupport.extractCandidateTags(
                "ja-JP", "en-US", "fr-FR;q=0.5, zh-CN;q=0.9, *;q=0.1"
        );
        assertThat(candidates).containsExactly("ja-JP", "en-US", "zh-CN", "fr-FR");
    }

    @Test
    @DisplayName("强 ETag 应纳入租户、语种与内容摘要并兼容多值/弱标签 If-None-Match 匹配")
    void shouldComputeStrongEtagAndMatchIfNoneMatch() {
        Map<String, String> messages = Map.of("ui.login.title", "Sign In");
        String etagTenant0 = I18nLocaleSupport.computeStrongEtag(0L, "en-US", messages);
        String etagTenant200 = I18nLocaleSupport.computeStrongEtag(200L, "en-US", messages);
        String etagOtherContent = I18nLocaleSupport.computeStrongEtag(0L, "en-US", Map.of("ui.login.title", "Login"));

        assertThat(etagTenant0).startsWith("\"v1-").endsWith("\"");
        assertThat(etagTenant0).isNotEqualTo(etagTenant200);
        assertThat(etagTenant0).isNotEqualTo(etagOtherContent);

        assertThat(I18nLocaleSupport.matchesIfNoneMatch(etagTenant0, etagTenant0)).isTrue();
        assertThat(I18nLocaleSupport.matchesIfNoneMatch("\"other\", W/" + etagTenant0, etagTenant0)).isTrue();
        assertThat(I18nLocaleSupport.matchesIfNoneMatch("*", etagTenant0)).isTrue();
        assertThat(I18nLocaleSupport.matchesIfNoneMatch(etagTenant200, etagTenant0)).isFalse();
        assertThat(I18nLocaleSupport.matchesIfNoneMatch(null, etagTenant0)).isFalse();
    }

    private static ExtI18nLanguage lang(String code, int isDefault) {
        ExtI18nLanguage lang = new ExtI18nLanguage();
        lang.setLocaleCode(code);
        lang.setIsDefault(isDefault);
        lang.setStatus(0);
        return lang;
    }
}
