package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 门户公开资料管理端分页与详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalDownloadAdminVO {

    private Long id;
    private Long categoryId;
    private String categoryName;
    private String defaultTitle;
    private Map<String, String> titleI18n;
    private Map<String, String> summaryI18n;
    private String coverKey;
    private String coverUrl;
    private String fileKey;
    private String fileName;
    private String fileExt;
    private Long fileSize;
    private String versionLabel;
    private Integer status;
    private Integer sort;
    private Long downloadCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
