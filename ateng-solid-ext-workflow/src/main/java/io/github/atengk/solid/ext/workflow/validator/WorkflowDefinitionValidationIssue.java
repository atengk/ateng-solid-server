package io.github.atengk.solid.ext.workflow.validator;

import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;

import java.io.Serial;
import java.io.Serializable;

/**
 * 流程定义发布前与干跑阶段的单条强校验诊断问题记录。
 *
 * @param resultCode 对应的规范业务错误码
 * @param path       定位路径（如节点 ID、表单路径 {@code subform.child} 或字段路径）
 * @param message    中文可阅读错误说明
 * @author Ateng
 * @since 2026-12-15
 */
public record WorkflowDefinitionValidationIssue(
        ExtWorkflowResultCode resultCode,
        String path,
        String message
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
