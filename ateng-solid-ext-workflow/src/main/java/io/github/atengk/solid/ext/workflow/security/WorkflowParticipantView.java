package io.github.atengk.solid.ext.workflow.security;

import java.util.Collections;
import java.util.Set;

/**
 * 当前用户在指定流程实例中的真实参与身份与关联节点视图快照。
 *
 * @param starter       是否为该实例发起人
 * @param taskNodeIds   该用户担任过任意待办或已办任务的节点标识集合
 * @param autoCcNodeIds 该用户通过自动抄送节点（{@code CC_TASK}）收到抄送的节点标识集合
 * @param hasManualCc   该用户是否收到过未绑定流程节点的人工抄送记录
 * @author Ateng
 * @since 2026-12-15
 */
public record WorkflowParticipantView(
        boolean starter,
        Set<String> taskNodeIds,
        Set<String> autoCcNodeIds,
        boolean hasManualCc
) {

    /**
     * 构造空非参与人快照。
     *
     * @return 非参与人快照
     */
    public static WorkflowParticipantView none() {
        return new WorkflowParticipantView(false, Collections.emptySet(), Collections.emptySet(), false);
    }

    /**
     * 判断当前用户是否以任一身份参与过该流程实例（发起人、审批任务受派人或抄送接收人）。
     *
     * @return true 表示属于合法实例参与人
     */
    public boolean isParticipant() {
        return starter
                || (taskNodeIds != null && !taskNodeIds.isEmpty())
                || (autoCcNodeIds != null && !autoCcNodeIds.isEmpty())
                || hasManualCc;
    }
}
