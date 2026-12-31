package io.github.atengk.solid.ext.portal.vo;

import lombok.Builder;
import lombok.Getter;

import java.util.List;
import java.util.Map;

/**
 * 门户公开引导接口（{@code GET /portal/bootstrap}）返回视图。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Builder
public class PortalBootstrapVO {

    private final Long siteId;
    private final String siteCode;
    private final String primaryDomain;
    private final String defaultLocale;
    private final String currentLocale;
    private final List<String> enabledLocales;
    private final String siteName;
    private final String siteTagline;
    private final String slogan;
    private final String seoTitleSuffix;
    private final String seoDescription;
    private final String seoKeywords;
    private final String themePrimaryColor;
    private final String defaultColorMode;
    private final String logoUrl;
    private final String darkLogoUrl;
    private final String faviconUrl;
    private final String icpNumber;
    private final String icpUrl;
    private final String policeNumber;
    private final String policeUrl;
    private final String contactEmail;
    private final String contactPhone;
    private final String contactAddress;
    private final String copyrightText;
    private final String footerSummary;
    private final List<Map<String, Object>> socialLinks;
    private final List<PortalNavVO> headerNavs;
    private final List<PortalNavVO> footerNavs;
    private final Boolean leadEnabled;
    private final Boolean leadCaptchaEnabled;
    private final Long siteVersion;
    private final Boolean previewMode;
}
