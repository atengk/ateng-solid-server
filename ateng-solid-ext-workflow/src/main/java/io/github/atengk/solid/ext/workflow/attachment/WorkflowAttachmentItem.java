package io.github.atengk.solid.ext.workflow.attachment;

import java.io.Serial;
import java.io.Serializable;

/**
 * 审批附件完成上传后向前端返回的脱敏展示信息（绝不返回内部 {@code objectKey} 或存储桶路径）。
 *
 * @param fileId      附件主键（雪花 ID）
 * @param fileName    安全原始文件名
 * @param fileSize    真实落盘字节大小
 * @param contentType 核验后的安全 MIME 类型
 * @author Ateng
 * @since 2026-12-15
 */
public record WorkflowAttachmentItem(
        Long fileId,
        String fileName,
        Long fileSize,
        String contentType
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
