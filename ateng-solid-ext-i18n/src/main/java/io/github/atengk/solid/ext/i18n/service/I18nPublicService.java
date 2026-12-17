package io.github.atengk.solid.ext.i18n.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageCategory;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.support.I18nLocaleSupport;
import io.github.atengk.solid.ext.i18n.vo.I18nBundleVO;
import io.github.atengk.solid.ext.i18n.vo.I18nLanguageVO;
import io.github.atengk.solid.ext.i18n.vo.I18nPublicLanguagesVO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 公开运行态语种协商与前端 {@code UI} 语言包查询服务。
 *
 * <p>严格限定仅下发 {@code category = UI} 且 {@code status = 0} 的启用词条；
 * 登录态所属租户不可用时平滑退回平台基线 {@code 0} 而不抛错阻塞登录页。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nPublicService {

    private final ExtI18nLanguageMapper languageMapper;
    private final ExtI18nMessageMapper messageMapper;
    private final SolidExtI18nProperties properties;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;

    /**
     * 构建公开运行态查询服务。
     *
     * @param languageMapper              语种 Mapper
     * @param messageMapper               词条 Mapper
     * @param properties                  多语言扩展配置属性
     * @param remoteTenantServiceProvider 远程租户可用性检查服务提供器
     */
    public I18nPublicService(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            SolidExtI18nProperties properties,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider
    ) {
        this.languageMapper = languageMapper;
        this.messageMapper = messageMapper;
        this.properties = properties;
        this.remoteTenantServiceProvider = remoteTenantServiceProvider;
    }

    /**
     * 查询公开启用语种列表并返回本次协商结果。
     *
     * @param candidateTags 按优先级排列的候选语种标签
     * @return {@link I18nPublicLanguagesVO}
     */
    public I18nPublicLanguagesVO getPublicLanguages(List<String> candidateTags) {
        List<ExtI18nLanguage> enabledLanguages = loadEnabledLanguages();
        String configuredDefault = properties.resolveNormalizedDefaultLocale();
        String defaultLocale = I18nLocaleSupport.resolvePlatformDefaultLocale(enabledLanguages, configuredDefault);
        String resolvedLocale = I18nLocaleSupport.negotiateLocale(candidateTags, enabledLanguages, configuredDefault);
        List<I18nLanguageVO> items = CollectionUtils.isEmpty(enabledLanguages)
                ? Collections.emptyList()
                : enabledLanguages.stream().map(I18nLanguageService::toVO).toList();
        return I18nPublicLanguagesVO.builder()
                .defaultLocale(defaultLocale)
                .resolvedLocale(resolvedLocale)
                .languages(items)
                .build();
    }

    /**
     * 查询指定候选语种与生效租户的公开 {@code UI} 合并词条包及强 {@code ETag}。
     *
     * @param candidateTags     按优先级排列的候选语种标签
     * @param requestedTenantId 控制器解析后的可选租户 ID（匿名恒传 {@code 0L}）
     * @return 仅含 {@code UI} 分类启用词条的语言包视图对象
     */
    public I18nBundleVO getPublicBundle(List<String> candidateTags, Long requestedTenantId) {
        List<ExtI18nLanguage> enabledLanguages = loadEnabledLanguages();
        String configuredDefault = properties.resolveNormalizedDefaultLocale();
        String defaultLocale = I18nLocaleSupport.resolvePlatformDefaultLocale(enabledLanguages, configuredDefault);
        String resolvedLocale = I18nLocaleSupport.negotiateLocale(candidateTags, enabledLanguages, configuredDefault);
        long effectiveTenantId = resolveSafeEffectiveTenantId(requestedTenantId);

        Map<String, String> mergedMessages = loadUiMessages(effectiveTenantId, resolvedLocale);
        String etag = I18nLocaleSupport.computeStrongEtag(effectiveTenantId, resolvedLocale, mergedMessages);
        return I18nBundleVO.builder()
                .locale(resolvedLocale)
                .defaultLocale(defaultLocale)
                .tenantId(effectiveTenantId)
                .etag(etag)
                .messages(mergedMessages)
                .build();
    }

    private long resolveSafeEffectiveTenantId(Long requestedTenantId) {
        if (requestedTenantId == null || requestedTenantId <= SolidConstants.PLATFORM_TENANT_ID) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (remoteTenantService != null && !remoteTenantService.isTenantAvailable(requestedTenantId)) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        return requestedTenantId;
    }

    private List<ExtI18nLanguage> loadEnabledLanguages() {
        List<ExtI18nLanguage> rows = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectList(
                Wrappers.<ExtI18nLanguage>lambdaQuery()
                        .eq(ExtI18nLanguage::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByAsc(ExtI18nLanguage::getSort)
                        .orderByAsc(ExtI18nLanguage::getId)
        ));
        return CollectionUtils.isEmpty(rows) ? Collections.emptyList() : rows;
    }

    private Map<String, String> loadUiMessages(long effectiveTenantId, String resolvedLocale) {
        return TenantContextHolder.runWithoutTenant(() -> {
            List<Long> targetTenants = effectiveTenantId == SolidConstants.PLATFORM_TENANT_ID
                    ? List.of(SolidConstants.PLATFORM_TENANT_ID)
                    : List.of(SolidConstants.PLATFORM_TENANT_ID, effectiveTenantId);
            List<ExtI18nMessage> rows = messageMapper.selectList(
                    Wrappers.<ExtI18nMessage>lambdaQuery()
                            .select(ExtI18nMessage::getTenantId, ExtI18nMessage::getMessageKey, ExtI18nMessage::getMessageValue)
                            .in(ExtI18nMessage::getTenantId, targetTenants)
                            .eq(ExtI18nMessage::getLocaleCode, resolvedLocale)
                            .eq(ExtI18nMessage::getCategory, I18nMessageCategory.UI.name())
                            .eq(ExtI18nMessage::getStatus, CommonStatusEnum.NORMAL.getCode())
            );
            if (CollectionUtils.isEmpty(rows)) {
                return Collections.emptyMap();
            }

            // 先写入平台基线，再以租户覆写压在平台基线之上
            Map<String, String> merged = new TreeMap<>();
            for (ExtI18nMessage row : rows) {
                if (row != null && SolidConstants.PLATFORM_TENANT_ID.equals(row.getTenantId())
                        && StringUtils.hasText(row.getMessageKey()) && row.getMessageValue() != null) {
                    merged.put(row.getMessageKey(), row.getMessageValue());
                }
            }
            if (effectiveTenantId != SolidConstants.PLATFORM_TENANT_ID) {
                for (ExtI18nMessage row : rows) {
                    if (row != null && Long.valueOf(effectiveTenantId).equals(row.getTenantId())
                            && StringUtils.hasText(row.getMessageKey()) && row.getMessageValue() != null) {
                        merged.put(row.getMessageKey(), row.getMessageValue());
                    }
                }
            }
            return merged.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(merged);
        });
    }
}
