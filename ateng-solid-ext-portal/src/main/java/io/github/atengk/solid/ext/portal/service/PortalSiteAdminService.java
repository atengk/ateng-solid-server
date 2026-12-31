package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSiteI18n;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalSiteStatusEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteMapper;
import io.github.atengk.solid.ext.portal.request.PortalSiteUpdateRequest;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaStorageHelper;
import io.github.atengk.solid.ext.portal.support.PortalUrlAndDomainValidator;
import io.github.atengk.solid.ext.portal.vo.PortalSiteAdminVO;
import io.github.atengk.solid.ext.portal.vo.PortalSiteI18nVO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 门户站点配置管理核心服务（1:1 租户站点懒初始化、品牌/多语/备案/留资触达配置更新与字段级 Diff 审计弱联动）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class PortalSiteAdminService {

    /**
     * 字段变更审计业务类型：门户站点配置
     */
    public static final String AUDIT_BIZ_TYPE_SITE = "PORTAL_SITE";

    private static final String DEFAULT_LOCALE = "zh-CN";
    private static final String DEFAULT_ENABLED_LOCALES_JSON = "[\"zh-CN\",\"en-US\"]";
    private static final String DEFAULT_THEME_COLOR = "#1D4ED8";

    private final ExtPortalSiteMapper siteMapper;
    private final ExtPortalSiteI18nMapper siteI18nMapper;
    private final PortalAdminAccessSupport accessSupport;
    private final PortalMediaStorageHelper mediaStorageHelper;
    private final PortalSiteCacheService cacheService;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<RemoteRecipientService> remoteRecipientServiceProvider;
    private final ObjectProvider<AuditDiffService> auditDiffServiceProvider;
    private final ObjectMapper objectMapper;

    /**
     * 获取当前工作租户的门户站点完整配置；若该租户尚未建站则自动幂等懒初始化。
     *
     * @return 站点完整管理视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalSiteAdminVO getCurrentSite() {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = getOrInitSiteEntity(tenantId);
        return toAdminVO(site);
    }

    /**
     * 更新当前工作租户门户站点基础品牌、多语种配置、备案与留资触达策略。
     *
     * @param request 站点更新请求参数
     * @return 更新后的站点完整管理视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalSiteAdminVO updateCurrentSite(PortalSiteUpdateRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = getOrInitSiteEntity(tenantId);
        Map<String, Object> beforeSnapshot = buildAuditSnapshot(site);

        // 1. 校验并更新站点编码（全局唯一，跨租户查重）
        if (StringUtils.hasText(request.getSiteCode())) {
            String normalizedCode = PortalUrlAndDomainValidator.validateSiteCode(request.getSiteCode());
            if (!normalizedCode.equals(site.getSiteCode())) {
                assertSiteCodeUnique(normalizedCode, site.getId());
                site.setSiteCode(normalizedCode);
            }
        }

        // 2. 校验状态、多语种、主题色与公开媒体键
        if (request.getStatus() != null) {
            if (PortalSiteStatusEnum.fromCode(request.getStatus()) == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_SITE_NOT_FOUND, "站点状态仅支持 1(在线) 或 0(维护下线)");
            }
            site.setStatus(request.getStatus());
        }
        String defaultLocale = PortalUrlAndDomainValidator.validateLocaleCode(request.getDefaultLocale());
        List<String> enabledLocales = PortalJsonHelper.normalizeEnabledLocales(defaultLocale, request.getEnabledLocales());
        site.setDefaultLocale(defaultLocale);
        site.setEnabledLocalesJson(PortalJsonHelper.toJson(objectMapper, enabledLocales));

        site.setThemePrimaryColor(PortalUrlAndDomainValidator.validateOptionalHexColor(request.getThemePrimaryColor()));
        site.setDefaultColorMode(PortalUrlAndDomainValidator.normalizeColorMode(request.getDefaultColorMode()));
        site.setLogoKey(mediaStorageHelper.validatePersistablePublicImageKey(tenantId, request.getLogoKey(), false, "浅色 Logo"));
        site.setDarkLogoKey(mediaStorageHelper.validatePersistablePublicImageKey(tenantId, request.getDarkLogoKey(), false, "深色 Logo"));
        site.setFaviconKey(mediaStorageHelper.validatePersistablePublicImageKey(tenantId, request.getFaviconKey(), false, "Favicon"));

        // 3. 校验备案与社媒安全链接、留资触达配置
        site.setIcpNumber(trimToNull(request.getIcpNumber()));
        site.setIcpUrl(PortalUrlAndDomainValidator.validateSafeLinkUrl(request.getIcpUrl(), false, false, "ICP 备案链接"));
        site.setPoliceNumber(trimToNull(request.getPoliceNumber()));
        site.setPoliceUrl(PortalUrlAndDomainValidator.validateSafeLinkUrl(request.getPoliceUrl(), false, false, "公网安备链接"));
        site.setContactEmail(trimToNull(request.getContactEmail()));
        site.setContactPhone(trimToNull(request.getContactPhone()));
        site.setSocialLinksJson(serializeSocialLinks(request.getSocialLinks()));
        List<Long> verifiedNotifyUsers = validateNotifyUserIds(tenantId, request.getLeadNotifyUserIds());
        site.setLeadNotifyUserIdsJson(serializeUniqueLongIds(verifiedNotifyUsers));
        site.setLeadMessageTemplateCode(trimToNull(request.getLeadMessageTemplateCode()));
        site.setLeadMessageReceiversJson(serializeUniqueStrings(request.getLeadMessageReceivers()));

        // 4. 递增站点乐观版本号并写库
        long nextVersion = (site.getSiteVersion() != null ? site.getSiteVersion() : 1L) + 1L;
        site.setSiteVersion(nextVersion);
        siteMapper.updateById(site);

        // 5. 同步更新多语种从表
        if (request.getTranslations() != null) {
            upsertTranslations(tenantId, site.getId(), request.getTranslations());
        }

        // 6. 弱联动字段级 Diff 审计（仅审计扩展开启时生效）
        recordSiteAuditDiff(tenantId, site, beforeSnapshot, buildAuditSnapshot(site));
        return toAdminVO(site);
    }

    /**
     * 获取当前工作租户门户站点实体；若尚未建站则自动幂等懒初始化（供同域域名/导航/区块服务复用）。
     *
     * @param tenantId 目标工作租户主键
     * @return 门户站点实体
     */
    public ExtPortalSite getOrInitSiteEntity(Long tenantId) {
        ExtPortalSite existing = siteMapper.selectOne(Wrappers.<ExtPortalSite>lambdaQuery()
                .eq(ExtPortalSite::getTenantId, tenantId)
                .last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }
        return lazyInitializeSite(tenantId);
    }

    /**
     * 递增指定门户站点的缓存乐观版本号并返回最新值（用于域名、导航、区块及内容发布变更时刷新强 {@code ETag}）。
     *
     * @param tenantId 归属租户主键
     * @param siteId   站点主键
     * @return 递增后的最新版本号
     */
    public long incrementSiteVersion(Long tenantId, Long siteId) {
        ExtPortalSite site = siteMapper.selectOne(Wrappers.<ExtPortalSite>lambdaQuery()
                .eq(ExtPortalSite::getTenantId, tenantId)
                .eq(ExtPortalSite::getId, siteId)
                .last("LIMIT 1"));
        if (site == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_SITE_NOT_FOUND);
        }
        long nextVersion = (site.getSiteVersion() != null ? site.getSiteVersion() : 1L) + 1L;
        siteMapper.update(null, Wrappers.<ExtPortalSite>lambdaUpdate()
                .eq(ExtPortalSite::getTenantId, tenantId)
                .eq(ExtPortalSite::getId, siteId)
                .set(ExtPortalSite::getSiteVersion, nextVersion));
        return nextVersion;
    }

    /**
     * 同步更新站点主表的权威主域名冗余快照并递增版本号（由域名服务在单事务内调用）。
     *
     * @param tenantId      归属租户主键
     * @param siteId        站点主键
     * @param primaryDomain 最新权威主域名（无绑定域名时为 {@code null}）
     */
    public void syncPrimaryDomainAndBumpVersion(Long tenantId, Long siteId, String primaryDomain) {
        ExtPortalSite site = siteMapper.selectOne(Wrappers.<ExtPortalSite>lambdaQuery()
                .eq(ExtPortalSite::getTenantId, tenantId)
                .eq(ExtPortalSite::getId, siteId)
                .last("LIMIT 1"));
        if (site == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_SITE_NOT_FOUND);
        }
        long nextVersion = (site.getSiteVersion() != null ? site.getSiteVersion() : 1L) + 1L;
        siteMapper.update(null, Wrappers.<ExtPortalSite>lambdaUpdate()
                .eq(ExtPortalSite::getTenantId, tenantId)
                .eq(ExtPortalSite::getId, siteId)
                .set(ExtPortalSite::getPrimaryDomain, primaryDomain)
                .set(ExtPortalSite::getSiteVersion, nextVersion));
    }

    private ExtPortalSite lazyInitializeSite(Long tenantId) {
        TenantAuthDTO tenantMeta = resolveTenantMeta(tenantId);
        String defaultCode = resolveInitialSiteCode(tenantId, tenantMeta);
        String defaultName = tenantMeta != null && StringUtils.hasText(tenantMeta.getTenantName())
                ? tenantMeta.getTenantName().trim()
                : (SolidConstants.PLATFORM_TENANT_ID.equals(tenantId) ? "Ateng Solid" : "企业官网");

        ExtPortalSite created = new ExtPortalSite();
        created.setTenantId(tenantId);
        created.setSiteCode(defaultCode);
        created.setStatus(PortalSiteStatusEnum.ONLINE.getCode());
        created.setDefaultLocale(DEFAULT_LOCALE);
        created.setEnabledLocalesJson(DEFAULT_ENABLED_LOCALES_JSON);
        created.setThemePrimaryColor(DEFAULT_THEME_COLOR);
        created.setDefaultColorMode("system");
        created.setSiteVersion(1L);

        try {
            siteMapper.insert(created);
            ExtPortalSiteI18n zhI18n = new ExtPortalSiteI18n();
            zhI18n.setTenantId(tenantId);
            zhI18n.setSiteId(created.getId());
            zhI18n.setLocaleCode(DEFAULT_LOCALE);
            zhI18n.setSiteName(defaultName);
            siteI18nMapper.insert(zhI18n);
            return created;
        } catch (DuplicateKeyException ex) {
            // 并发首次进入后台时按唯一键兜底回查已有站点行
            ExtPortalSite concurrent = siteMapper.selectOne(Wrappers.<ExtPortalSite>lambdaQuery()
                    .eq(ExtPortalSite::getTenantId, tenantId)
                    .last("LIMIT 1"));
            if (concurrent != null) {
                return concurrent;
            }
            throw ex;
        }
    }

    private TenantAuthDTO resolveTenantMeta(Long tenantId) {
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (remoteTenantService == null) {
            return null;
        }
        try {
            return remoteTenantService.getTenantById(tenantId);
        } catch (RuntimeException ex) {
            log.warn("懒初始化门户站点时读取租户摘要失败，降级使用默认编码: tenantId={}, msg={}", tenantId, ex.getMessage());
            return null;
        }
    }

    private String resolveInitialSiteCode(Long tenantId, TenantAuthDTO tenantMeta) {
        if (SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)) {
            return "000000";
        }
        if (tenantMeta != null && StringUtils.hasText(tenantMeta.getTenantCode())) {
            String candidate = PortalUrlAndDomainValidator.normalizeOptionalSiteCode(tenantMeta.getTenantCode());
            if (candidate != null && !isSiteCodeOccupied(candidate, null)) {
                return candidate;
            }
        }
        String fallback = "t" + tenantId;
        if (fallback.length() > 32) {
            fallback = fallback.substring(0, 32);
        }
        return fallback.toLowerCase(Locale.ROOT);
    }

    private void assertSiteCodeUnique(String normalizedCode, Long excludeSiteId) {
        if (isSiteCodeOccupied(normalizedCode, excludeSiteId)) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_SITE_CODE_INVALID_OR_DUPLICATE,
                    "站点编码已被其他站点占用: " + normalizedCode
            );
        }
    }

    private boolean isSiteCodeOccupied(String normalizedCode, Long excludeSiteId) {
        Long count = TenantContextHolder.runWithoutTenant(() -> siteMapper.selectCount(
                Wrappers.<ExtPortalSite>lambdaQuery()
                        .eq(ExtPortalSite::getSiteCode, normalizedCode)
                        .ne(excludeSiteId != null, ExtPortalSite::getId, excludeSiteId)
        ));
        return count != null && count > 0L;
    }

    private void upsertTranslations(Long tenantId, Long siteId, List<PortalSiteUpdateRequest.SiteI18nItem> items) {
        List<ExtPortalSiteI18n> existingList = siteI18nMapper.selectList(
                Wrappers.<ExtPortalSiteI18n>lambdaQuery()
                        .eq(ExtPortalSiteI18n::getTenantId, tenantId)
                        .eq(ExtPortalSiteI18n::getSiteId, siteId)
        );
        Map<String, ExtPortalSiteI18n> existingByLocale = new LinkedHashMap<>();
        for (ExtPortalSiteI18n row : existingList) {
            existingByLocale.put(row.getLocaleCode(), row);
        }

        Set<String> seenLocales = new LinkedHashSet<>();
        for (PortalSiteUpdateRequest.SiteI18nItem item : items) {
            String locale = PortalUrlAndDomainValidator.validateLocaleCode(item.getLocaleCode());
            if (!seenLocales.add(locale)) {
                continue;
            }
            ExtPortalSiteI18n target = existingByLocale.get(locale);
            if (target == null) {
                target = new ExtPortalSiteI18n();
                target.setTenantId(tenantId);
                target.setSiteId(siteId);
                target.setLocaleCode(locale);
                applyI18nFields(target, item);
                siteI18nMapper.insert(target);
            } else {
                applyI18nFields(target, item);
                siteI18nMapper.updateById(target);
            }
        }
    }

    private static void applyI18nFields(ExtPortalSiteI18n entity, PortalSiteUpdateRequest.SiteI18nItem item) {
        entity.setSiteName(item.getSiteName().trim());
        entity.setSiteTagline(trimToNull(item.getSiteTagline()));
        entity.setSlogan(trimToNull(item.getSlogan()));
        entity.setSeoTitleSuffix(trimToNull(item.getSeoTitleSuffix()));
        entity.setSeoDescription(trimToNull(item.getSeoDescription()));
        entity.setSeoKeywords(trimToNull(item.getSeoKeywords()));
        entity.setContactAddress(trimToNull(item.getContactAddress()));
        entity.setCopyrightText(trimToNull(item.getCopyrightText()));
        entity.setFooterSummary(trimToNull(item.getFooterSummary()));
    }

    private String serializeSocialLinks(List<PortalSiteUpdateRequest.SocialLinkItem> items) {
        if (CollectionUtils.isEmpty(items)) {
            return "[]";
        }
        List<Map<String, Object>> normalized = new ArrayList<>();
        for (PortalSiteUpdateRequest.SocialLinkItem item : items) {
            String safeUrl = PortalUrlAndDomainValidator.validateSafeLinkUrl(item.getUrl(), false, true, "社媒外链");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", item.getLabel().trim());
            if (StringUtils.hasText(item.getIcon())) {
                row.put("icon", item.getIcon().trim());
            }
            row.put("url", safeUrl);
            normalized.add(row);
        }
        return PortalJsonHelper.toJson(objectMapper, normalized);
    }

    private List<Long> validateNotifyUserIds(Long tenantId, List<Long> rawUserIds) {
        if (CollectionUtils.isEmpty(rawUserIds)) {
            return Collections.emptyList();
        }
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (Long id : rawUserIds) {
            if (id != null && id > 0L) {
                uniqueIds.add(id);
            }
        }
        if (uniqueIds.isEmpty()) {
            return Collections.emptyList();
        }
        RemoteRecipientService recipientService = remoteRecipientServiceProvider != null
                ? remoteRecipientServiceProvider.getIfAvailable()
                : null;
        if (recipientService != null) {
            List<Long> requested = new ArrayList<>(uniqueIds);
            List<Long> active = recipientService.resolveActiveUserIdsByUserIds(tenantId, requested, requested.size());
            if (active == null || active.size() != requested.size()) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_ASSIGNEE_INVALID);
            }
            return active;
        }
        return new ArrayList<>(uniqueIds);
    }

    private String serializeUniqueLongIds(List<Long> ids) {
        if (CollectionUtils.isEmpty(ids)) {
            return "[]";
        }
        Set<Long> unique = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null && id > 0L) {
                unique.add(id);
            }
        }
        return PortalJsonHelper.toJson(objectMapper, unique);
    }

    private String serializeUniqueStrings(List<String> values) {
        if (CollectionUtils.isEmpty(values)) {
            return "[]";
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String val : values) {
            if (StringUtils.hasText(val)) {
                unique.add(val.trim());
            }
        }
        return PortalJsonHelper.toJson(objectMapper, unique);
    }

    private PortalSiteAdminVO toAdminVO(ExtPortalSite site) {
        List<ExtPortalSiteI18n> i18nRows = siteI18nMapper.selectList(
                Wrappers.<ExtPortalSiteI18n>lambdaQuery()
                        .eq(ExtPortalSiteI18n::getTenantId, site.getTenantId())
                        .eq(ExtPortalSiteI18n::getSiteId, site.getId())
                        .orderByAsc(ExtPortalSiteI18n::getId)
        );
        List<PortalSiteI18nVO> translations = i18nRows.stream()
                .map(row -> PortalSiteI18nVO.builder()
                        .localeCode(row.getLocaleCode())
                        .siteName(row.getSiteName())
                        .siteTagline(row.getSiteTagline())
                        .slogan(row.getSlogan())
                        .seoTitleSuffix(row.getSeoTitleSuffix())
                        .seoDescription(row.getSeoDescription())
                        .seoKeywords(row.getSeoKeywords())
                        .contactAddress(row.getContactAddress())
                        .copyrightText(row.getCopyrightText())
                        .footerSummary(row.getFooterSummary())
                        .build())
                .toList();

        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : DEFAULT_LOCALE;
        List<String> enabledLocales = PortalJsonHelper.normalizeEnabledLocales(
                defaultLocale,
                PortalJsonHelper.parseStringList(objectMapper, site.getEnabledLocalesJson())
        );

        return PortalSiteAdminVO.builder()
                .id(site.getId())
                .tenantId(site.getTenantId())
                .siteCode(site.getSiteCode())
                .primaryDomain(site.getPrimaryDomain())
                .status(site.getStatus())
                .defaultLocale(defaultLocale)
                .enabledLocales(enabledLocales)
                .themePrimaryColor(site.getThemePrimaryColor())
                .defaultColorMode(site.getDefaultColorMode())
                .logoKey(site.getLogoKey())
                .logoUrl(mediaStorageHelper.resolvePublicImageUrl(site.getLogoKey()))
                .darkLogoKey(site.getDarkLogoKey())
                .darkLogoUrl(mediaStorageHelper.resolvePublicImageUrl(site.getDarkLogoKey()))
                .faviconKey(site.getFaviconKey())
                .faviconUrl(mediaStorageHelper.resolvePublicImageUrl(site.getFaviconKey()))
                .icpNumber(site.getIcpNumber())
                .icpUrl(site.getIcpUrl())
                .policeNumber(site.getPoliceNumber())
                .policeUrl(site.getPoliceUrl())
                .contactEmail(site.getContactEmail())
                .contactPhone(site.getContactPhone())
                .socialLinks(PortalJsonHelper.parseMapList(objectMapper, site.getSocialLinksJson()))
                .leadNotifyUserIds(PortalJsonHelper.parseLongList(objectMapper, site.getLeadNotifyUserIdsJson()))
                .leadMessageTemplateCode(site.getLeadMessageTemplateCode())
                .leadMessageReceivers(PortalJsonHelper.parseStringList(objectMapper, site.getLeadMessageReceiversJson()))
                .siteVersion(site.getSiteVersion())
                .translations(translations)
                .updateTime(site.getUpdateTime())
                .build();
    }

    private void recordSiteAuditDiff(
            Long tenantId,
            ExtPortalSite site,
            Map<String, Object> before,
            Map<String, Object> after
    ) {
        AuditDiffService auditDiff = auditDiffServiceProvider != null ? auditDiffServiceProvider.getIfAvailable() : null;
        if (auditDiff == null || !auditDiff.isEnabled()) {
            return;
        }
        cacheService.runAfterCommit(() -> {
            try {
                auditDiff.recordObjectDiff(
                        AUDIT_BIZ_TYPE_SITE,
                        "门户站点配置",
                        String.valueOf(site.getId()),
                        site.getSiteCode(),
                        OperateTypeEnum.UPDATE,
                        before,
                        after,
                        Collections.singletonMap("tenantIdOverride", tenantId)
                );
            } catch (RuntimeException ex) {
                log.warn("记录门户站点字段变更审计失败（已忽略保留主事务）: siteId={}, msg={}", site.getId(), ex.getMessage());
            }
        });
    }

    private static Map<String, Object> buildAuditSnapshot(ExtPortalSite site) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("siteCode", site.getSiteCode());
        map.put("status", site.getStatus());
        map.put("defaultLocale", site.getDefaultLocale());
        map.put("enabledLocalesJson", site.getEnabledLocalesJson());
        map.put("themePrimaryColor", site.getThemePrimaryColor());
        map.put("defaultColorMode", site.getDefaultColorMode());
        map.put("icpNumber", site.getIcpNumber());
        map.put("policeNumber", site.getPoliceNumber());
        map.put("leadNotifyUserIdsJson", site.getLeadNotifyUserIdsJson());
        map.put("leadMessageTemplateCode", site.getLeadMessageTemplateCode());
        return map;
    }

    private static String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }
}
