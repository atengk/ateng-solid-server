package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.portal.cache.PortalPreviewTokenService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalNav;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSiteI18n;
import io.github.atengk.solid.ext.portal.enums.PortalNavPositionEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalNavMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteI18nMapper;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaUrlResolver;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.support.PortalSiteResolver;
import io.github.atengk.solid.ext.portal.vo.PortalBootstrapVO;
import io.github.atengk.solid.ext.portal.vo.PortalNavVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 门户公开引导接口聚合服务（{@code GET /portal/bootstrap}）。
 * <p>
 * 强制先经 {@link PortalSiteResolver} 执行无入站上下文污染解析与实时双门控，
 * 再统一在 {@link TenantContextHolder#runWithTenant} 栈帧内装配页壳品牌、导航树与强 {@code ETag}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalPublicBootstrapService {

    private final PortalSiteResolver siteResolver;
    private final PortalPreviewTokenService previewTokenService;
    private final ExtPortalSiteI18nMapper siteI18nMapper;
    private final ExtPortalNavMapper navMapper;
    private final PortalNavAdminService navAdminService;
    private final PortalMediaUrlResolver mediaUrlResolver;
    private final SolidExtPortalProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 装配指定公开请求的门户引导配置与强 {@code ETag}。
     *
     * @param context Web 边界提取的只读请求上下文
     * @return 引导视图载荷与强 {@code ETag} 封装
     */
    public BootstrapResult getBootstrap(PortalRequestContext context) {
        boolean hasToken = context != null && StringUtils.hasText(context.previewToken());
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, hasToken);
        if (hasToken) {
            previewTokenService.validateForSiteBootstrap(context.previewToken(), resolved.tenantId());
        }
        return TenantContextHolder.runWithTenant(
                String.valueOf(resolved.tenantId()),
                () -> buildBootstrapResult(resolved, hasToken)
        );
    }

    private BootstrapResult buildBootstrapResult(PortalSiteResolver.ResolvedPortalSite resolved, boolean previewMode) {
        ExtPortalSite site = resolved.site();
        Long tenantId = resolved.tenantId();
        String targetLocale = resolved.resolvedLocale();
        String defaultLocale = resolved.defaultLocale();

        // 1. 一次批量拉取目标语种与默认语种翻译，缺译优雅回退站点默认语种保障页壳完整
        List<ExtPortalSiteI18n> i18nRows = siteI18nMapper.selectList(
                Wrappers.<ExtPortalSiteI18n>lambdaQuery()
                        .eq(ExtPortalSiteI18n::getTenantId, tenantId)
                        .eq(ExtPortalSiteI18n::getSiteId, site.getId())
        );
        ExtPortalSiteI18n primaryI18n = findByLocale(i18nRows, targetLocale);
        ExtPortalSiteI18n fallbackI18n = findByLocale(i18nRows, defaultLocale);

        // 2. 一次拉取全部可见导航并按 HEADER / FOOTER 拆装两级树（零 N+1 查询）
        List<ExtPortalNav> visibleNavs = navMapper.selectList(
                Wrappers.<ExtPortalNav>lambdaQuery()
                        .eq(ExtPortalNav::getTenantId, tenantId)
                        .eq(ExtPortalNav::getSiteId, site.getId())
                        .eq(ExtPortalNav::getVisible, 1)
                        .orderByAsc(ExtPortalNav::getSort)
                        .orderByAsc(ExtPortalNav::getId)
        );
        List<ExtPortalNav> headerRows = new ArrayList<>();
        List<ExtPortalNav> footerRows = new ArrayList<>();
        for (ExtPortalNav nav : visibleNavs) {
            if (PortalNavPositionEnum.FOOTER.getCode().equals(nav.getPosition())) {
                footerRows.add(nav);
            } else {
                headerRows.add(nav);
            }
        }
        List<PortalNavVO> headerNavs = navAdminService.buildTwoLevelTree(headerRows, targetLocale, defaultLocale, false);
        List<PortalNavVO> footerNavs = navAdminService.buildTwoLevelTree(footerRows, targetLocale, defaultLocale, false);

        boolean leadEnabled = properties != null && properties.getLead() != null && properties.getLead().isEnabled();
        boolean leadCaptchaEnabled = leadEnabled
                && properties.getLead().isCaptchaEnabled();

        PortalBootstrapVO vo = PortalBootstrapVO.builder()
                .siteId(site.getId())
                .siteCode(site.getSiteCode())
                .primaryDomain(site.getPrimaryDomain())
                .defaultLocale(defaultLocale)
                .currentLocale(targetLocale)
                .enabledLocales(resolved.enabledLocales())
                .siteName(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getSiteName))
                .siteTagline(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getSiteTagline))
                .slogan(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getSlogan))
                .seoTitleSuffix(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getSeoTitleSuffix))
                .seoDescription(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getSeoDescription))
                .seoKeywords(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getSeoKeywords))
                .themePrimaryColor(site.getThemePrimaryColor())
                .defaultColorMode(site.getDefaultColorMode())
                .logoUrl(mediaUrlResolver.resolvePublicImageUrl(site.getLogoKey()))
                .darkLogoUrl(mediaUrlResolver.resolvePublicImageUrl(site.getDarkLogoKey()))
                .faviconUrl(mediaUrlResolver.resolvePublicImageUrl(site.getFaviconKey()))
                .icpNumber(site.getIcpNumber())
                .icpUrl(site.getIcpUrl())
                .policeNumber(site.getPoliceNumber())
                .policeUrl(site.getPoliceUrl())
                .contactEmail(site.getContactEmail())
                .contactPhone(site.getContactPhone())
                .contactAddress(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getContactAddress))
                .copyrightText(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getCopyrightText))
                .footerSummary(pickText(primaryI18n, fallbackI18n, ExtPortalSiteI18n::getFooterSummary))
                .socialLinks(PortalJsonHelper.parseMapList(objectMapper, site.getSocialLinksJson()))
                .headerNavs(headerNavs)
                .footerNavs(footerNavs)
                .leadEnabled(leadEnabled)
                .leadCaptchaEnabled(leadCaptchaEnabled)
                .siteVersion(site.getSiteVersion() != null ? site.getSiteVersion() : 1L)
                .previewMode(previewMode)
                .build();

        if (previewMode) {
            return new BootstrapResult(vo, null, true);
        }
        String seedMeta = tenantId + ":" + targetLocale + ":" + vo.getSiteVersion();
        String etag = PortalJsonHelper.computeStrongEtag(objectMapper, seedMeta, vo);
        return new BootstrapResult(vo, etag, false);
    }

    private static ExtPortalSiteI18n findByLocale(List<ExtPortalSiteI18n> rows, String locale) {
        if (!StringUtils.hasText(locale)) {
            return null;
        }
        for (ExtPortalSiteI18n row : rows) {
            if (locale.equalsIgnoreCase(row.getLocaleCode())) {
                return row;
            }
        }
        return null;
    }

    private static String pickText(
            ExtPortalSiteI18n primary,
            ExtPortalSiteI18n fallback,
            java.util.function.Function<ExtPortalSiteI18n, String> getter
    ) {
        if (primary != null) {
            String value = getter.apply(primary);
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        if (fallback != null) {
            String value = getter.apply(fallback);
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    /**
     * 公开引导接口封装结果（包含强 {@code ETag} 与预览标记）。
     *
     * @param payload     引导视图载荷
     * @param etag        强 {@code ETag}（带双引号）
     * @param previewMode 是否为草稿预览态
     */
    public record BootstrapResult(PortalBootstrapVO payload, String etag, boolean previewMode) {
    }
}
