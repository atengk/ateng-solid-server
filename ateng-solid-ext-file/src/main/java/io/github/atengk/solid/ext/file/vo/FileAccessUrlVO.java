package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 文件访问链接响应模型（显式区分永久公开直链与短效预签名链接）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileAccessUrlVO {

    /**
     * 附件主键
     */
    private Long id;

    /**
     * 实际可访问地址
     */
    private String url;

    /**
     * 链接类型（PUBLIC_DIRECT=永久公开直链，PRESIGNED=限时预签名链接）
     */
    private String urlType;

    /**
     * 内容处置方式（attachment / inline）
     */
    private String disposition;

    /**
     * 预签名过期时间（Asia/Shanghai；PUBLIC_DIRECT 时为 null）
     */
    private LocalDateTime expireAt;
}
