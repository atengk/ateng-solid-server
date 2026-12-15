package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 完成审批附件上传并校验魔数落库请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowAttachmentCompleteRequest {

    /**
     * 初始化上传会话返回的唯一票据令牌
     */
    @NotBlank(message = "上传会话令牌不能为空")
    @Size(max = 128, message = "上传会话令牌长度不能超过 128 个字符")
    private String uploadToken;
}
