package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 个人常用审批语新增与修改请求体。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class WorkflowApprovalPhraseSaveRequest {

    /**
     * 常用审批语正文（去空白后 1 ~ 200 字符）
     */
    @NotBlank(message = "常用审批语内容不能为空")
    @Size(max = 200, message = "常用审批语长度不能超过 200 个字符")
    private String content;

    /**
     * 可选展示排序号（升序，默认 0）
     */
    private Integer sort;
}
