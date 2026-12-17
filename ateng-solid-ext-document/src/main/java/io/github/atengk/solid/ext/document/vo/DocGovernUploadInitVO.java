package io.github.atengk.solid.ext.document.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 大 PDF 三模自适应上传会话初始化响应视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocGovernUploadInitVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 会话唯一高熵令牌
     */
    private String uploadToken;

    /**
     * 实际裁决的传输协议模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 单片字节大小上限
     */
    private long partSize;

    /**
     * 分片总数
     */
    private int totalParts;

    /**
     * 单文件预签名上传地址（仅 PRESIGNED_SINGLE 非空）
     */
    private String uploadUrl;

    /**
     * 单文件直传附加请求头
     */
    private Map<String, String> uploadHeaders;

    /**
     * 分片直传地址清单（仅 PRESIGNED_MULTIPART 非空）
     */
    private List<DocGovernUploadPartUrlVO> partUrls;

    /**
     * 上传会话过期时间
     */
    private LocalDateTime expireAt;
}
