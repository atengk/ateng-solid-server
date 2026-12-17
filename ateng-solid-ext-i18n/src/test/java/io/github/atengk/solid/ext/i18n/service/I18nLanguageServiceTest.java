package io.github.atengk.solid.ext.i18n.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageCreateRequest;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageStatusRequest;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageUpdateRequest;
import io.github.atengk.solid.ext.i18n.support.I18nCacheSyncSupport;
import io.github.atengk.solid.ext.i18n.support.I18nOperatorContext;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link I18nLanguageService} 平台排他写权、默认/最后启用保护、引用禁删与 BCP-47 归一化单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class I18nLanguageServiceTest {

    private static final I18nOperatorContext PLATFORM_ADMIN =
            new I18nOperatorContext(0L, 0L, 1L, "admin", true);
    private static final I18nOperatorContext OBSERVING_SUPER_ADMIN =
            new I18nOperatorContext(200L, 0L, 1L, "admin", true);
    private static final I18nOperatorContext TENANT_ADMIN =
            new I18nOperatorContext(200L, 200L, 2001L, "tenantAdmin", false);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExtI18nLanguage.class);
        TableInfoHelper.initTableInfo(assistant, ExtI18nMessage.class);
    }

    @Test
    @DisplayName("普通租户与跨租户观察态执行语种写操作均应抛出 125007")
    void shouldRejectNonPlatformOrObservingWrites() {
        Fixtures fixtures = newFixtures();
        I18nLanguageCreateRequest createReq = new I18nLanguageCreateRequest();
        createReq.setLocaleCode("ja-JP");
        createReq.setDisplayName("日本語");

        assertThatThrownBy(() -> fixtures.service().createLanguage(createReq, OBSERVING_SUPER_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.PLATFORM_LANGUAGE_ONLY.getCode());

        assertThatThrownBy(() -> fixtures.service().createLanguage(createReq, TENANT_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.PLATFORM_LANGUAGE_ONLY.getCode());

        assertThatThrownBy(() -> fixtures.service().deleteLanguage(64102L, OBSERVING_SUPER_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.PLATFORM_LANGUAGE_ONLY.getCode());
    }

    @Test
    @DisplayName("新增语种应归一化 BCP-47 标签、校验重复并拒绝将停用语种设为默认")
    void shouldValidateCreateRules() {
        Fixtures fixtures = newFixtures();
        I18nLanguageCreateRequest disabledDefault = new I18nLanguageCreateRequest();
        disabledDefault.setLocaleCode("ja_jp");
        disabledDefault.setDisplayName("日本語");
        disabledDefault.setStatus(1);
        disabledDefault.setIsDefault(true);
        assertThatThrownBy(() -> fixtures.service().createLanguage(disabledDefault, PLATFORM_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.DISABLED_LANGUAGE_CANNOT_BE_DEFAULT.getCode());

        when(fixtures.languageMapper().selectCount(any())).thenReturn(1L);
        I18nLanguageCreateRequest duplicate = new I18nLanguageCreateRequest();
        duplicate.setLocaleCode("ja_jp");
        duplicate.setDisplayName("日本語");
        assertThatThrownBy(() -> fixtures.service().createLanguage(duplicate, PLATFORM_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.LANGUAGE_ALREADY_EXISTS.getCode());

        when(fixtures.languageMapper().selectCount(any())).thenReturn(0L);
        I18nLanguageCreateRequest valid = new I18nLanguageCreateRequest();
        valid.setLocaleCode("ja_jp");
        valid.setDisplayName("日本語");
        valid.setEnglishName("Japanese");
        valid.setSort(3);
        fixtures.service().createLanguage(valid, PLATFORM_ADMIN);

        ArgumentCaptor<ExtI18nLanguage> captor = ArgumentCaptor.forClass(ExtI18nLanguage.class);
        verify(fixtures.languageMapper()).insert(captor.capture());
        assertThat(captor.getValue().getLocaleCode()).isEqualTo("ja-JP");
        verify(fixtures.cacheSyncSupport()).refreshBucket("0", "ja-JP");
    }

    @Test
    @DisplayName("修改语种不应篡改 localeCode 且停用/删除/设默认均应执行不变量保护")
    void shouldProtectDefaultLastEnabledAndReferencedLanguages() {
        Fixtures fixtures = newFixtures();
        ExtI18nLanguage zh = lang(64101L, "zh-CN", 1, 0);
        ExtI18nLanguage en = lang(64102L, "en-US", 0, 0);
        ExtI18nLanguage disabledFr = lang(64103L, "fr-FR", 0, 1);

        when(fixtures.languageMapper().selectById(64101L)).thenReturn(zh);
        when(fixtures.languageMapper().selectById(64102L)).thenReturn(en);
        when(fixtures.languageMapper().selectById(64103L)).thenReturn(disabledFr);

        // 1. 修改名称不影响 localeCode
        I18nLanguageUpdateRequest updateReq = new I18nLanguageUpdateRequest();
        updateReq.setDisplayName("中文（简体）");
        updateReq.setSort(1);
        fixtures.service().updateLanguage(64101L, updateReq, PLATFORM_ADMIN);
        assertThat(zh.getLocaleCode()).isEqualTo("zh-CN");
        assertThat(zh.getDisplayName()).isEqualTo("中文（简体）");

        // 2. 停用默认语种拦截 125004
        I18nLanguageStatusRequest disableReq = new I18nLanguageStatusRequest();
        disableReq.setStatus(1);
        assertThatThrownBy(() -> fixtures.service().updateStatus(64101L, disableReq, PLATFORM_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.DEFAULT_LANGUAGE_PROTECTED.getCode());

        // 3. 停用最后启用语种拦截 125016
        when(fixtures.languageMapper().selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> fixtures.service().updateStatus(64102L, disableReq, PLATFORM_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.LAST_ENABLED_LANGUAGE_PROTECTED.getCode());

        // 4. 停用语种设默认拦截 125005
        assertThatThrownBy(() -> fixtures.service().setDefaultLanguage(64103L, PLATFORM_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.DISABLED_LANGUAGE_CANNOT_BE_DEFAULT.getCode());

        // 5. 删除默认语种拦截 125004
        assertThatThrownBy(() -> fixtures.service().deleteLanguage(64101L, PLATFORM_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.DEFAULT_LANGUAGE_PROTECTED.getCode());

        // 6. 删除有词条引用语种拦截 125006
        when(fixtures.messageMapper().selectCount(any())).thenReturn(3L);
        assertThatThrownBy(() -> fixtures.service().deleteLanguage(64102L, PLATFORM_ADMIN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtI18nResultCode.LANGUAGE_IN_USE.getCode());

        // 7. 无引用非默认语种物理删除并驱逐 L2 缓存
        when(fixtures.messageMapper().selectCount(any())).thenReturn(0L);
        fixtures.service().deleteLanguage(64103L, PLATFORM_ADMIN);
        verify(fixtures.languageMapper()).deleteById(64103L);
        verify(fixtures.cacheSyncSupport()).evictLocale("fr-FR");
    }

    private static Fixtures newFixtures() {
        ExtI18nLanguageMapper langMapper = mock(ExtI18nLanguageMapper.class);
        ExtI18nMessageMapper msgMapper = mock(ExtI18nMessageMapper.class);
        I18nCacheSyncSupport cacheSync = mock(I18nCacheSyncSupport.class);
        doAnswer(inv -> {
            Runnable action = inv.getArgument(0);
            action.run();
            return null;
        }).when(cacheSync).runAfterCommit(any(Runnable.class));
        return new Fixtures(new I18nLanguageService(langMapper, msgMapper, cacheSync), langMapper, msgMapper, cacheSync);
    }

    private static ExtI18nLanguage lang(Long id, String code, int isDefault, int status) {
        ExtI18nLanguage lang = new ExtI18nLanguage();
        lang.setId(id);
        lang.setLocaleCode(code);
        lang.setDisplayName(code);
        lang.setIsDefault(isDefault);
        lang.setStatus(status);
        return lang;
    }

    private record Fixtures(
            I18nLanguageService service,
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
    }
}
