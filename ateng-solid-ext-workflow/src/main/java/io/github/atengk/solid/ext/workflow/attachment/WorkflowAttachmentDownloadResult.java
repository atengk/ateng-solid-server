package io.github.atengk.solid.ext.workflow.attachment;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 审批附件现签受控下载短链响应模型（默认 5 分钟失效，强制 {@code Content-Disposition: attachment}）。
 *
 * @param fileId      附件主键
 * @param fileName    安全展示文件名
 * @param contentType 安全 MIME 类型
 * @param fileSize    文件字节大小
 * @param downloadUrl 预签名受控下载短链
 * @param expireAt    短链过期时间
 * @author Ateng
 * @since 2026-12-15
 */
public record WorkflowAttachmentDownloadResult(
        Long fileId,
        String fileName,
        String contentType,
        Long fileSize,
        String downloadUrl,
        LocalDateTime expireAt
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
