package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 门户公开资料下载分页列表项视图对象（{@code GET /portal/downloads}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalDownloadVO {

    private Long id;
    private Long categoryId;
    private String categoryCode;
    private String categoryName;
    private String title;
    private String summary;
    private String coverUrl;
    private String fileName;
    private String fileExt;
    private Long fileSize;
    private String versionLabel;
    private Integer sort;
    private Long downloadCount;
    private LocalDateTime updateTime;
}
