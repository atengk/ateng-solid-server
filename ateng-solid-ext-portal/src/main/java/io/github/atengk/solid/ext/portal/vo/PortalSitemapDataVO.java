package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 门户公开 Sitemap 元数据视图对象（{@code GET /portal/sitemap-data}，零反射入站 Host，仅基于站点权威主域名）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalSitemapDataVO {

    /**
     * 站点权威主域名（来自 {@code ext_portal_site.primary_domain}，绝不反射入站 Host）
     */
    private String primaryDomain;

    /**
     * 站点默认语种
     */
    private String defaultLocale;

    /**
     * 站点已启用语种列表
     */
    private List<String> enabledLocales;

    /**
     * 已发布公开内容条目精简元组列表
     */
    private List<SitemapEntryItem> entries;

    /**
     * 单条 Sitemap 内容条目元数据。
     */
    @Getter
    @Setter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SitemapEntryItem {

        private String entryType;
        private String slug;
        private List<String> availableLocales;
        private LocalDateTime updateTime;
    }
}
