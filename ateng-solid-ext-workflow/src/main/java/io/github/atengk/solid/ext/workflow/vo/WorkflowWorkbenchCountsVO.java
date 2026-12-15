package io.github.atengk.solid.ext.workflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 我的审批工作台各 Tab 徽标统计视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowWorkbenchCountsVO {

    /**
     * 待我审批的未决任务数量
     */
    private long todoCount;

    /**
     * 抄送给我的未读记录数量
     */
    private long unreadCcCount;

    /**
     * 我发起且处于退回待重提状态的实例数量
     */
    private long returnedCount;
}
