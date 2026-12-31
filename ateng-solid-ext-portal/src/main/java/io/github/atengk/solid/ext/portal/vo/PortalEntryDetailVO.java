package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 门户公开内容与品牌单页详情视图对象（单次内嵌关联产品/案例/资料及上下篇，零瀑布流）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalEntryDetailVO {

    private Long id;
    private String entryType;
    private Long categoryId;
    private String categoryCode;
    private String categoryName;
    private String slug;
    private String localeCode;
    private String status;
    private String title;
    private String summary;
    private String contentMd;
    private String coverUrl;
    private Integer isPinned;
    private Integer isFeatured;
    private Integer sort;
    private Long viewCount;
    private LocalDateTime publishTime;
    private LocalDateTime updateTime;
    private String seoTitle;
    private String seoDescription;
    private String seoKeywords;
    private Map<String, Object> extra;
    private Map<String, Object> extraI18n;
    private List<PortalEntryCardVO> relatedProducts;
    private List<PortalEntryCardVO> relatedCases;
    private List<PortalRelatedDownloadVO> relatedDownloads;
    private PortalEntryBriefVO prevEntry;
    private PortalEntryBriefVO nextEntry;
    private boolean previewMode;
}
