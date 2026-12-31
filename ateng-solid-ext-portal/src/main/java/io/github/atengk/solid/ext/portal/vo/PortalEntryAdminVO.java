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
 * 门户内容与帮助文档管理端分页与详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalEntryAdminVO {

    private Long id;
    private String entryType;
    private Long categoryId;
    private String categoryName;
    private String slug;
    private String coverKey;
    private String coverUrl;
    private String status;
    private LocalDateTime publishTime;
    private Integer isPinned;
    private Integer isFeatured;
    private Integer sort;
    private Long viewCount;
    private String defaultTitle;
    private List<String> availableLocales;
    private Map<String, Object> extra;
    private List<PortalEntryI18nVO> translations;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
