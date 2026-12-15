package io.github.atengk.solid.ext.workflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 流程定义干跑校验结果视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowValidationVO {

    /**
     * 是否全部通过图谱与规范强校验
     */
    private boolean valid;

    /**
     * 诊断问题列表（通过时为空列表）
     */
    @Builder.Default
    private List<WorkflowValidationIssueVO> issues = Collections.emptyList();
}
