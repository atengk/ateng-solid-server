package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 门户内容详情内嵌关联公开资料摘要视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalRelatedDownloadVO {

    private Long id;
    private String title;
    private String summary;
    private String coverUrl;
    private String fileName;
    private String fileExt;
    private Long fileSize;
    private String versionLabel;
    private Long downloadCount;
}
