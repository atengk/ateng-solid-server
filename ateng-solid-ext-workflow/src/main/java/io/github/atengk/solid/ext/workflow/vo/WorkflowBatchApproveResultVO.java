package io.github.atengk.solid.ext.workflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 快捷批量同意待办任务聚合结果视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowBatchApproveResultVO {

    /**
     * 去重后本次提交处理的总任务条数
     */
    private int totalCount;

    /**
     * 审批通过条数
     */
    private int successCount;

    /**
     * 审批失败条数（含因存在必填字段被 120026 拦截的条目）
     */
    private int failCount;

    /**
     * 逐条执行明细列表（按去重后的请求顺序排列）
     */
    @Builder.Default
    private List<WorkflowBatchApproveItemVO> items = Collections.emptyList();
}
