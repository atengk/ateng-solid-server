package io.github.atengk.solid.ext.workflow.validator;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 流程定义干跑与发布前全量强校验结果汇总。
 *
 * @param valid  是否全部通过校验
 * @param issues 发现的问题列表（通过时为空不可变列表）
 * @author Ateng
 * @since 2026-12-15
 */
public record WorkflowDefinitionValidationResult(
        boolean valid,
        List<WorkflowDefinitionValidationIssue> issues
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 构造通过态校验结果。
     *
     * @return 通过结果
     */
    public static WorkflowDefinitionValidationResult ok() {
        return new WorkflowDefinitionValidationResult(true, Collections.emptyList());
    }

    /**
     * 按诊断问题集合构建结果。
     *
     * @param issues 问题列表
     * @return 校验结果
     */
    public static WorkflowDefinitionValidationResult of(List<WorkflowDefinitionValidationIssue> issues) {
        if (issues == null || issues.isEmpty()) {
            return ok();
        }
        return new WorkflowDefinitionValidationResult(false, List.copyOf(issues));
    }
}
