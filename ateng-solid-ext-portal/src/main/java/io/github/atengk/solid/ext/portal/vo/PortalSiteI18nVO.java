package io.github.atengk.solid.ext.portal.vo;

import lombok.Builder;
import lombok.Getter;

/**
 * 门户站点单语种品牌与 SEO 配置视图。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Builder
public class PortalSiteI18nVO {

    private final String localeCode;
    private final String siteName;
    private final String siteTagline;
    private final String slogan;
    private final String seoTitleSuffix;
    private final String seoDescription;
    private final String seoKeywords;
    private final String contactAddress;
    private final String copyrightText;
    private final String footerSummary;
}
