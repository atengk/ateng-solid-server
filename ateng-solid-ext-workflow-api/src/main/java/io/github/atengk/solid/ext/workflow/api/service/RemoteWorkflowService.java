package io.github.atengk.solid.ext.workflow.api.service;

import io.github.atengk.solid.ext.workflow.api.command.WorkflowRemoteStartCommand;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteHistoryDTO;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteInstanceDTO;

import java.util.List;

/**
 * 审批工作流跨模块远程契约服务（供外部业务扩展或微服务按 {@code bizType} + {@code bizKey} 接入审批能力）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface RemoteWorkflowService {

    /**
     * 在指定租户下代发起或由业务单据触发发起一个新的审批流程实例。
     *
     * @param command 远程发起流程命令
     * @return 新建后的流程实例只读视图
     */
    WorkflowRemoteInstanceDTO startProcess(WorkflowRemoteStartCommand command);

    /**
     * 查询指定租户下的流程实例详情。
     *
     * @param tenantId   显式定界的租户主键，不可为 {@code null}
     * @param instanceId 流程实例主键，不可为 {@code null}
     * @return 流程实例只读视图
     */
    WorkflowRemoteInstanceDTO getInstance(Long tenantId, Long instanceId);

    /**
     * 在指定租户下以操作人身份撤回在途流程实例。
     *
     * @param tenantId       显式定界的租户主键，不可为 {@code null}
     * @param operatorUserId 操作人用户主键（须为原发起人），不可为 {@code null}
     * @param instanceId     流程实例主键，不可为 {@code null}
     * @param comment        撤回原因说明
     * @return 撤回后的流程实例只读视图
     */
    WorkflowRemoteInstanceDTO withdraw(Long tenantId, Long operatorUserId, Long instanceId, String comment);

    /**
     * 在指定租户下强制终止流程实例（通常用于业务单据作废或特权管控协同）。
     *
     * @param tenantId       显式定界的租户主键，不可为 {@code null}
     * @param operatorUserId 操作人用户主键，不可为 {@code null}
     * @param instanceId     流程实例主键，不可为 {@code null}
     * @param reason         强制终止原因说明（必填）
     * @return 终止后的流程实例只读视图
     */
    WorkflowRemoteInstanceDTO terminate(Long tenantId, Long operatorUserId, Long instanceId, String reason);

    /**
     * 查询指定租户下某个流程实例的全量审批流转历史列表。
     *
     * @param tenantId   显式定界的租户主键，不可为 {@code null}
     * @param instanceId 流程实例主键，不可为 {@code null}
     * @return 审批流转历史列表；无记录时保底返回空集合
     */
    List<WorkflowRemoteHistoryDTO> listTaskHistories(Long tenantId, Long instanceId);
}
