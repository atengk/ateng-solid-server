package io.github.atengk.solid.ext.portal.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.portal.autoconfigure.ExtPortalAutoConfiguration;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalSiteStatusEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteMapper;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 门户公开访问多租户安全站点解析器（零 Servlet 依赖）。
 * <p>
 * 严格遵循以下防串站安全闭环：
 * 1. <strong>彻底忽略入站 {@link TenantContextHolder}</strong>（免疫单体模式下同域后台登录态串染）；
 * 2. 单租户模式直接锁定平台默认租户 {@code 0}；多租户模式按可信域名缓存 ➔ 受控 {@code siteCode} 兜底反查，未命中直接抛 {@code 131001} 绝不回落租户 {@code 0}；
 * 3. 对非平台租户每次实时核验纯 L2 {@link RemoteTenantService#isTenantAvailable} 与 {@link RemoteExtensionService#resolveTenantGrantedExtensions}，
 * 任一不满足立即阻断抛 {@code 131003}；
 * 4. 校验站点维护态（非草稿预览抛 {@code 131002}）与显式请求语种是否已启用（未启用抛 {@code 131004}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalSiteResolver {

    private final ExtPortalSiteMapper siteMapper;
    private final PortalSiteCacheService cacheService;
    private final SolidExtPortalProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;
    private final ObjectMapper objectMapper;

    /**
     * 解析公开请求对应的权威门户站点、目标租户与协商语种（默认不旁路站点维护态）。
     *
     * @param context 控制器边界提取的只读请求上下文
     * @return 解析并通过双实时门控的门户站点上下文
     */
    public ResolvedPortalSite resolveForPublic(PortalRequestContext context) {
        return resolveForPublic(context, false);
    }

    /**
     * 解析公开请求对应的权威门户站点、目标租户与协商语种。
     *
     * @param context           控制器边界提取的只读请求上下文
     * @param bypassMaintenance 是否允许草稿预览令牌旁路站点维护态
     * @return 解析并通过双实时门控的门户站点上下文
     */
    public ResolvedPortalSite resolveForPublic(PortalRequestContext context, boolean bypassMaintenance) {
        PortalRequestContext safeContext = context != null
                ? context
                : new PortalRequestContext(null, null, null, null, null);
        // 1. 解析目标站点与归属租户（完全忽略入站 TenantContextHolder）
        ExtPortalSite site = isMultiTenantEnabled()
                ? resolveMultiTenantSite(safeContext)
                : resolveSingleTenantDefaultSite();

        Long siteTenantId = site.getTenantId() != null ? site.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        // 2. 多租户非平台站点每次实时核验纯 L2 租户可用性与套餐 portal 扩展授权
        if (isMultiTenantEnabled() && !SolidConstants.PLATFORM_TENANT_ID.equals(siteTenantId)) {
            verifyTenantAvailableAndPackageGranted(siteTenantId);
        }

        // 3. 校验站点维护状态（维护态非预览直接阻断返回 503 / 131002）
        if (!bypassMaintenance && !PortalSiteStatusEnum.ONLINE.getCode().equals(site.getStatus())) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_SITE_MAINTENANCE);
        }

        // 4. 解析已启用语种并校验显式请求语种是否合法启用（未启用硬返 404 / 131004）
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale())
                ? site.getDefaultLocale().trim()
                : "zh-CN";
        List<String> enabledLocales = PortalJsonHelper.normalizeEnabledLocales(
                defaultLocale,
                PortalJsonHelper.parseStringList(objectMapper, site.getEnabledLocalesJson())
        );
        String resolvedLocale = resolveLocale(safeContext.explicitLocale(), defaultLocale, enabledLocales);

        return new ResolvedPortalSite(site, siteTenantId, defaultLocale, resolvedLocale, enabledLocales);
    }

    /**
     * 校验非平台租户当前是否可用且套餐仍授予 {@code portal} 扩展权限（供定时发布与多租户解析复用）。
     *
     * @param tenantId 目标租户主键
     * @return 可用且具备门户套餐授权返回 {@code true}
     */
    public boolean isTenantEligibleForPortal(Long tenantId) {
        if (tenantId == null) {
            return false;
        }
        if (!isMultiTenantEnabled() || SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)) {
            return true;
        }
        RemoteTenantService tenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (tenantService != null && !tenantService.isTenantAvailable(tenantId)) {
            return false;
        }
        RemoteExtensionService extensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (extensionService != null) {
            List<String> granted = extensionService.resolveTenantGrantedExtensions(
                    tenantId,
                    List.of(ExtPortalAutoConfiguration.EXTENSION_ID)
            );
            return !CollectionUtils.isEmpty(granted)
                    && granted.contains(ExtPortalAutoConfiguration.EXTENSION_ID);
        }
        return true;
    }

    private ExtPortalSite resolveSingleTenantDefaultSite() {
        ExtPortalSite site = TenantContextHolder.runWithoutTenant(() ->
                siteMapper.selectOne(Wrappers.<ExtPortalSite>lambdaQuery()
                        .eq(ExtPortalSite::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                        .last("LIMIT 1"))
        );
        if (site == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_SITE_NOT_FOUND);
        }
        return site;
    }

    private ExtPortalSite resolveMultiTenantSite(PortalRequestContext context) {
        // 优先按规范化外网主机名经 L1/L2 缓存反查域名映射
        if (StringUtils.hasText(context.normalizedHost())) {
            PortalSiteCacheService.DomainBinding binding = cacheService.lookupDomainBinding(context.normalizedHost());
            if (binding != null && binding.siteId() != null) {
                ExtPortalSite site = TenantContextHolder.runWithoutTenant(() ->
                        siteMapper.selectById(binding.siteId())
                );
                if (site != null) {
                    return site;
                }
            }
        }

        // 未命中域名时，仅当配置允许兜底且入参携带合法 siteCode 时按 site_code 精确反查
        if (properties != null && properties.isAllowSiteCodeFallback() && StringUtils.hasText(context.siteCode())) {
            String normalizedCode = PortalUrlAndDomainValidator.normalizeOptionalSiteCode(context.siteCode());
            if (normalizedCode != null) {
                ExtPortalSite fallbackSite = TenantContextHolder.runWithoutTenant(() ->
                        siteMapper.selectOne(Wrappers.<ExtPortalSite>lambdaQuery()
                                .eq(ExtPortalSite::getSiteCode, normalizedCode)
                                .last("LIMIT 1"))
                );
                if (fallbackSite != null) {
                    return fallbackSite;
                }
            }
        }

        // 未命中任何绑定域名与受控兜底编码，Fail-Closed 硬返 404 绝不回落平台默认站 0
        throw new BusinessException(ExtPortalResultCode.PORTAL_SITE_NOT_FOUND);
    }

    private void verifyTenantAvailableAndPackageGranted(Long tenantId) {
        if (!isTenantEligibleForPortal(tenantId)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_TENANT_UNAVAILABLE);
        }
    }

    private static String resolveLocale(String explicitLocale, String defaultLocale, List<String> enabledLocales) {
        if (!StringUtils.hasText(explicitLocale)) {
            return defaultLocale;
        }
        String normalized = PortalUrlAndDomainValidator.validateLocaleCode(explicitLocale);
        for (String enabled : enabledLocales) {
            if (enabled.equalsIgnoreCase(normalized)) {
                return enabled;
            }
        }
        throw new BusinessException(ExtPortalResultCode.PORTAL_LOCALE_NOT_ENABLED);
    }

    private boolean isMultiTenantEnabled() {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        return tenantProps != null && tenantProps.isEnabled();
    }

    /**
     * 通过双实时门控解析后的门户站点运行态上下文。
     *
     * @param site           权威门户站点实体
     * @param tenantId       目标租户主键
     * @param defaultLocale  站点默认语种
     * @param resolvedLocale 当前请求最终协商语种
     * @param enabledLocales 站点已启用语种列表
     */
    public record ResolvedPortalSite(
            ExtPortalSite site,
            Long tenantId,
            String defaultLocale,
            String resolvedLocale,
            List<String> enabledLocales
    ) {
    }
}
