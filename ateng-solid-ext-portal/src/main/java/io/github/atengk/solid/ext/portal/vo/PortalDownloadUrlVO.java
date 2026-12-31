package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 门户公开资料下载地址获取响应视图对象（{@code GET /portal/downloads/{id}/url}，返回 JSON 而非 HTTP 302）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalDownloadUrlVO {

    private Long id;
    private String url;
    private String fileName;
    private String fileExt;
    private Long fileSize;
    private Long downloadCount;
    private boolean presigned;
    private long expiresInSeconds;
}
