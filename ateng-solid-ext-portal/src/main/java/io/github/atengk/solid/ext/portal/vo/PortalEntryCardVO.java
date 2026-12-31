package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 门户公开内容摘要卡片视图对象（用于列表分页、首页橱窗内嵌及详情关联推荐）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalEntryCardVO {

    private Long id;
    private String entryType;
    private Long categoryId;
    private String categoryCode;
    private String categoryName;
    private String slug;
    private String localeCode;
    private String title;
    private String summary;
    private String coverUrl;
    private Integer isPinned;
    private Integer isFeatured;
    private Integer sort;
    private Long viewCount;
    private LocalDateTime publishTime;
    private LocalDateTime updateTime;
    private Map<String, Object> extra;
    private Map<String, Object> extraI18n;
}
