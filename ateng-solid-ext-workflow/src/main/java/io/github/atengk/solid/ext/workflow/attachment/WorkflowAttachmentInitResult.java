package io.github.atengk.solid.ext.workflow.attachment;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 审批附件上传初始化结果。
 *
 * @param uploadToken  上传会话令牌
 * @param uploadMode   生效上传协议模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
 * @param partSize     分片字节大小
 * @param totalParts   总分片数
 * @param uploadUrl    单直传预签名 PUT URL（非 PRESIGNED_SINGLE 时为 {@code null}）
 * @param uploadHeaders 预签名直传需透传的清洗后请求头
 * @param partUrls     多片预签名分片 URL 列表（仅 PRESIGNED_MULTIPART 时非空）
 * @param expireAt     上传票据失效时间
 * @author Ateng
 * @since 2026-12-15
 */
public record WorkflowAttachmentInitResult(
        String uploadToken,
        String uploadMode,
        long partSize,
        int totalParts,
        String uploadUrl,
        Map<String, String> uploadHeaders,
        List<PartPresignedUrl> partUrls,
        LocalDateTime expireAt
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 分片预签名直传链接明细。
     *
     * @param partNumber 1-based 分片序号
     * @param uploadUrl  分片 PUT 预签名地址
     * @param headers    安全清洗后的请求头
     */
    public record PartPresignedUrl(
            int partNumber,
            String uploadUrl,
            Map<String, String> headers
    ) implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;
    }
}
