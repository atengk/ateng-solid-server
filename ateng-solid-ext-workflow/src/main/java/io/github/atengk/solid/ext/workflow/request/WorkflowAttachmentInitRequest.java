package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 初始化审批附件三模安全上传会话请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowAttachmentInitRequest {

    /**
     * 原始文件名（扩展名须命中允许白名单）
     */
    @NotBlank(message = "文件名不能为空")
    @Size(max = 255, message = "文件名长度不能超过 255 个字符")
    private String fileName;

    /**
     * 声明文件字节大小
     */
    @NotNull(message = "文件大小不能为空")
    @Positive(message = "文件大小必须大于 0")
    private Long fileSize;

    /**
     * 可选客户端声明 MIME 类型
     */
    @Size(max = 128, message = "MIME 类型长度不能超过 128 个字符")
    private String contentType;
}
