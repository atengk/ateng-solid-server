package io.github.atengk.solid.ext.workflow.attachment;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 审批附件上传临时会话票据模型。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowAttachmentUploadSession implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 上传票据唯一令牌
     */
    private String uploadToken;

    /**
     * 所属工作租户主键
     */
    private Long tenantId;

    /**
     * 上传人用户主键
     */
    private Long uploaderId;

    /**
     * 预分配附件主键（雪花 ID）
     */
    private Long attachmentId;

    /**
     * 对象存储相对键
     */
    private String objectKey;

    /**
     * 净化后的安全原始文件名
     */
    private String fileName;

    /**
     * 规范小写扩展名
     */
    private String fileExt;

    /**
     * 声明的安全 MIME 内容类型
     */
    private String contentType;

    /**
     * 声明总字节数
     */
    private Long expectedSize;

    /**
     * 分片大小（字节）
     */
    private Long partSize;

    /**
     * 总分片数量
     */
    private Integer totalParts;

    /**
     * 实际生效的上传模式（PRESIGNED_SINGLE / PRESIGNED_MULTIPART / SERVER_PROXY）
     */
    private String uploadMode;

    /**
     * 多片上传通道标识
     */
    private String storageUploadId;

    /**
     * 已完成上传的分片序号集合（1-based）
     */
    @Builder.Default
    private Set<Integer> uploadedParts = new LinkedHashSet<>();

    /**
     * 会话状态（INIT / COMPLETING / ABORTED）
     */
    @Builder.Default
    private String status = "INIT";

    /**
     * 创建时间戳（毫秒）
     */
    private long createdAtEpochMs;

    /**
     * 过期时间戳（毫秒）
     */
    private long expireAtEpochMs;
}
