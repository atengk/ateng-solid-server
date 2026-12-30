package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 公开外链匿名脱敏元信息响应视图（严禁暴露 {@code objectKey}、{@code tenantId} 与任何上传人/创建人隐私）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileSharePublicMetaVO {

    /**
     * 公开分享短码
     */
    private String shareCode;

    /**
     * 脱敏展示的原始文件名
     */
    private String originalName;

    /**
     * 文件字节大小
     */
    private Long fileSize;

    /**
     * 小写扩展名
     */
    private String fileExt;

    /**
     * 是否需要输入提取码
     */
    private Boolean hasExtractCode;

    /**
     * 外链过期时间（空表示永不过期）
     */
    private LocalDateTime expireTime;

    /**
     * 最大下载次数上限（空表示不限）
     */
    private Integer maxDownloads;

    /**
     * 当前剩余可下载次数（空表示不限）
     */
    private Integer remainingDownloads;

    /**
     * 当前外链是否处于可提取可用态
     */
    private Boolean available;
}
