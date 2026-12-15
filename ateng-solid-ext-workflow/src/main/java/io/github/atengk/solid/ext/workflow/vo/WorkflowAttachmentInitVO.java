package io.github.atengk.solid.ext.workflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 审批附件上传初始化响应视图对象（三模自适应调度协议）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowAttachmentInitVO {

    /**
     * 本次上传会话令牌
     */
    private String uploadToken;

    /**
     * 生效上传模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 分片字节大小
     */
    private long partSize;

    /**
     * 总分片数
     */
    private int totalParts;

    /**
     * 单直传预签名 PUT URL（非单直传模式为 {@code null}）
     */
    private String uploadUrl;

    /**
     * 预签名直传请求头
     */
    @Builder.Default
    private Map<String, String> uploadHeaders = Collections.emptyMap();

    /**
     * 多片预签名分片列表
     */
    @Builder.Default
    private List<PartPresignedUrlVO> partUrls = Collections.emptyList();

    /**
     * 会话过期时间
     */
    private LocalDateTime expireAt;

    /**
     * 分片预签名上传链接明细。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PartPresignedUrlVO {

        private int partNumber;

        private String uploadUrl;

        @Builder.Default
        private Map<String, String> headers = Collections.emptyMap();
    }
}
