package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

/**
 * 文档产物 5 分钟短 TTL 预签名下载链接视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocRecordDownloadUrlVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 台账记录主键
     */
    private Long recordId;

    /**
     * 展示下载文件名
     */
    private String filename;

    /**
     * 预签名下载 URL（attachment 短链）
     */
    private String downloadUrl;

    /**
     * 链接过期时间
     */
    private Instant expireAt;
}
