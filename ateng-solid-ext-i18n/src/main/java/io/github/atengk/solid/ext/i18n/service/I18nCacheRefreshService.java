package io.github.atengk.solid.ext.i18n.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.support.I18nCacheSyncSupport;
import io.github.atengk.solid.ext.i18n.support.I18nLocaleSupport;
import io.github.atengk.solid.ext.i18n.vo.I18nCacheRefreshVO;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 动态多语言缓存手动预热刷新与集群失效广播服务（用于 Redis 意外清空等运维兜底）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nCacheRefreshService {

    private final ExtI18nLanguageMapper languageMapper;
    private final ExtI18nMessageMapper messageMapper;
    private final I18nCacheSyncSupport cacheSyncSupport;

    /**
     * 构建缓存手动刷新服务。
     *
     * @param languageMapper   语种 Mapper
     * @param messageMapper    词条 Mapper
     * @param cacheSyncSupport 缓存同步支撑
     */
    public I18nCacheRefreshService(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        this.languageMapper = languageMapper;
        this.messageMapper = messageMapper;
        this.cacheSyncSupport = cacheSyncSupport;
    }

    /**
     * 刷新指定语种或全部启用语种的 L2 词条桶并广播集群失效。
     *
     * @param rawLocaleCode 可选语种标签；为空时全量刷新
     * @return 刷新统计结果
     */
    public I18nCacheRefreshVO refresh(String rawLocaleCode) {
        String targetLocale = null;
        List<String> targetLocales;
        if (StringUtils.hasText(rawLocaleCode)) {
            targetLocale = I18nLocaleSupport.normalizeStrict(rawLocaleCode);
            String finalLocale = targetLocale;
            ExtI18nLanguage language = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectOne(
                    Wrappers.<ExtI18nLanguage>lambdaQuery().eq(ExtI18nLanguage::getLocaleCode, finalLocale)
            ));
            if (language == null) {
                throw new BusinessException(ExtI18nResultCode.LANGUAGE_NOT_FOUND);
            }
            targetLocales = CommonStatusEnum.NORMAL.getCode().equals(language.getStatus())
                    ? List.of(targetLocale)
                    : List.of();
        } else {
            targetLocales = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectList(
                    Wrappers.<ExtI18nLanguage>lambdaQuery()
                            .select(ExtI18nLanguage::getLocaleCode)
                            .eq(ExtI18nLanguage::getStatus, CommonStatusEnum.NORMAL.getCode())
                            .orderByAsc(ExtI18nLanguage::getSort)
                            .orderByAsc(ExtI18nLanguage::getId)
            )).stream()
                    .map(ExtI18nLanguage::getLocaleCode)
                    .filter(StringUtils::hasText)
                    .toList();
        }

        List<Long> activeTenantIds = TenantContextHolder.runWithoutTenant(messageMapper::selectDistinctActiveTenantIds);
        int refreshedTenants = CollectionUtils.isEmpty(activeTenantIds) ? 0 : activeTenantIds.size();
        int refreshedBuckets = cacheSyncSupport.warmupAndBroadcast(targetLocales, activeTenantIds, targetLocale);

        return I18nCacheRefreshVO.builder()
                .localeCode(targetLocale)
                .refreshedLanguages(targetLocales.size())
                .refreshedTenants(refreshedTenants)
                .refreshedBuckets(refreshedBuckets)
                .l2Writable(cacheSyncSupport.isWritableL2Available())
                .refreshedAt(LocalDateTime.now())
                .build();
    }
}
