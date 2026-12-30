package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 公开外链匿名提取校验通过后的强制附件下载链接响应视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileShareAccessVO {

    /**
     * 公开分享短码
     */
    private String shareCode;

    /**
     * 原始文件名
     */
    private String originalName;

    /**
     * 文件字节大小
     */
    private Long fileSize;

    /**
     * 短效强制 {@code Content-Disposition: attachment} 预签名下载链接（默认 3 分钟有效）
     */
    private String downloadUrl;

    /**
     * 预签名下载链接过期时间（Asia/Shanghai）
     */
    private LocalDateTime expireAt;

    /**
     * 本次扣减后的剩余可下载次数（不限次数时为空）
     */
    private Integer remainingDownloads;
}
