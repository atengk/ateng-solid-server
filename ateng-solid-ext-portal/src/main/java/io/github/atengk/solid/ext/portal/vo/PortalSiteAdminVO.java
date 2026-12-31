package io.github.atengk.solid.ext.portal.vo;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 管理端门户站点全局配置视图（包含原始对象键与解析后的实时预览地址、多语种配置与留资触达配置）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Builder
public class PortalSiteAdminVO {

    private final Long id;
    private final Long tenantId;
    private final String siteCode;
    private final String primaryDomain;
    private final Integer status;
    private final String defaultLocale;
    private final List<String> enabledLocales;
    private final String themePrimaryColor;
    private final String defaultColorMode;
    private final String logoKey;
    private final String logoUrl;
    private final String darkLogoKey;
    private final String darkLogoUrl;
    private final String faviconKey;
    private final String faviconUrl;
    private final String icpNumber;
    private final String icpUrl;
    private final String policeNumber;
    private final String policeUrl;
    private final String contactEmail;
    private final String contactPhone;
    private final List<Map<String, Object>> socialLinks;
    private final List<Long> leadNotifyUserIds;
    private final String leadMessageTemplateCode;
    private final List<String> leadMessageReceivers;
    private final Long siteVersion;
    private final List<PortalSiteI18nVO> translations;
    private final LocalDateTime updateTime;
}
