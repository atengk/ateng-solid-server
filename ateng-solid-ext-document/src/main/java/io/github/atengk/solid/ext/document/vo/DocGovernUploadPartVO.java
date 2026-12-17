package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * {@code SERVER_PROXY} 原始二进制分片代理上传回执视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocGovernUploadPartVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 上传会话令牌
     */
    private String uploadToken;

    /**
     * 已上传分片序号（1-based）
     */
    private int partNumber;

    /**
     * 本片实际接收字节数
     */
    private long partSize;
}
