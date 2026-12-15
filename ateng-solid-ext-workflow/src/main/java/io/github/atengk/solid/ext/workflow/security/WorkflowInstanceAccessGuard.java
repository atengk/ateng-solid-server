package io.github.atengk.solid.ext.workflow.security;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.model.domain.CcRecord;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.model.request.CcRecordQuery;
import io.github.atengk.boot.workflow.spi.repository.CcRecordRepository;
import io.github.atengk.boot.workflow.spi.repository.WorkflowTaskRepository;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.support.WorkflowNodePolicySupport;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 流程实例防越权（IDOR）与参与身份解析守卫。
 * <p>
 * 仅允许实例发起人、历史或待办任务受派人、抄送接收人或持监控权限管理员访问对应实例与附件，
 * 其余人员一律拦截抛出 {@code 120004}，禁止探测他人审批单据存在性。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class WorkflowInstanceAccessGuard {

    private static final int CC_SCAN_PAGE_SIZE = 200;

    private final WorkflowTaskRepository taskRepository;
    private final CcRecordRepository ccRecordRepository;

    /**
     * 解析指定用户在目标流程实例中的全部真实参与身份与关联节点集合。
     *
     * @param tenantIdStr 规范化租户标识字符串
     * @param instance    流程实例聚合
     * @param version     对应发布版本快照（可空，仅用于识别自动 CC_TASK 节点）
     * @param userId      当前用户主键
     * @return 参与身份视图快照
     */
    public WorkflowParticipantView resolveParticipation(
            String tenantIdStr,
            ProcessInstance instance,
            ProcessDefinitionVersion version,
            Long userId
    ) {
        if (instance == null || instance.getId() == null || userId == null || userId <= 0L) {
            return WorkflowParticipantView.none();
        }
        String userIdStr = String.valueOf(userId);
        boolean isStarter = Objects.equals(userIdStr, instance.getStarterId());

        Set<String> taskNodeIds = new LinkedHashSet<>();
        List<WorkflowTask> tasks = taskRepository.listByInstanceId(tenantIdStr, instance.getId());
        if (!CollectionUtils.isEmpty(tasks)) {
            for (WorkflowTask task : tasks) {
                if (task != null && Objects.equals(userIdStr, task.getAssigneeId())
                        && StringUtils.hasText(task.getNodeId())) {
                    taskNodeIds.add(task.getNodeId().trim());
                }
            }
        }

        Set<String> autoCcNodeIds = new LinkedHashSet<>();
        boolean hasManualCc = false;
        CcRecordQuery ccQuery = new CcRecordQuery();
        ccQuery.setInstanceId(instance.getId());
        ccQuery.setReceiverId(userIdStr);
        ccQuery.setCurrent(1L);
        ccQuery.setSize(CC_SCAN_PAGE_SIZE);
        PageResult<CcRecord> ccPage = ccRecordRepository.findPage(tenantIdStr, ccQuery);
        if (ccPage != null && !CollectionUtils.isEmpty(ccPage.getRecords())) {
            for (CcRecord cc : ccPage.getRecords()) {
                if (cc == null || !Objects.equals(userIdStr, cc.getReceiverId())) {
                    continue;
                }
                String nodeId = StringUtils.hasText(cc.getNodeId()) ? cc.getNodeId().trim() : null;
                if (nodeId != null && isAutoCcNode(version, nodeId)) {
                    autoCcNodeIds.add(nodeId);
                } else {
                    hasManualCc = true;
                }
            }
        }

        return new WorkflowParticipantView(
                isStarter,
                Collections.unmodifiableSet(taskNodeIds),
                Collections.unmodifiableSet(autoCcNodeIds),
                hasManualCc
        );
    }

    /**
     * 校验当前用户是否具备访问个人侧实例资源的合法身份（不满足时立即抛出 {@code 120004}）。
     *
     * @param tenantIdStr          规范化租户标识字符串
     * @param instance             流程实例聚合
     * @param version              对应发布版本快照（可空）
     * @param userId               当前用户主键
     * @param hasMonitorPermission 当前请求是否持有实例监控特权
     * @return 解析得到的参与身份快照（若为监控降落放行则返回空参与或实际参与视图）
     */
    public WorkflowParticipantView assertCanAccessInstance(
            String tenantIdStr,
            ProcessInstance instance,
            ProcessDefinitionVersion version,
            Long userId,
            boolean hasMonitorPermission
    ) {
        if (instance == null || !Objects.equals(tenantIdStr, instance.getTenantId())) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_INSTANCE_ACCESS_DENIED);
        }
        WorkflowParticipantView participation = resolveParticipation(tenantIdStr, instance, version, userId);
        if (!participation.isParticipant() && !hasMonitorPermission) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_INSTANCE_ACCESS_DENIED);
        }
        return participation;
    }

    private static boolean isAutoCcNode(ProcessDefinitionVersion version, String nodeId) {
        if (version == null || version.getGraph() == null) {
            return false;
        }
        WorkflowNode node = WorkflowNodePolicySupport.findNodeById(version.getGraph(), nodeId);
        return node != null && node.getNodeType() == WorkflowNodeType.CC_TASK;
    }
}
