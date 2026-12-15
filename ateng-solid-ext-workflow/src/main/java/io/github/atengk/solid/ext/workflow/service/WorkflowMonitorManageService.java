package io.github.atengk.solid.ext.workflow.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.web.trace.TraceUtil;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.WorkflowTaskStatus;
import io.github.atengk.boot.workflow.exception.WorkflowException;
import io.github.atengk.boot.workflow.exception.WorkflowResultCode;
import io.github.atengk.boot.workflow.model.domain.ExecutionToken;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinition;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.TaskHistory;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.model.request.ProcessInstanceQuery;
import io.github.atengk.boot.workflow.model.request.ReassignTaskRequest;
import io.github.atengk.boot.workflow.model.request.TerminateInstanceRequest;
import io.github.atengk.boot.workflow.model.vo.ProcessInstanceVO;
import io.github.atengk.boot.workflow.model.vo.TaskHistoryVO;
import io.github.atengk.boot.workflow.model.vo.WorkflowTaskVO;
import io.github.atengk.boot.workflow.spi.repository.ExecutionTokenRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.boot.workflow.spi.repository.TaskHistoryRepository;
import io.github.atengk.boot.workflow.spi.repository.WorkflowTaskRepository;
import io.github.atengk.boot.workflow.template.WorkflowTemplate;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.ext.workflow.api.event.WorkflowStatusChangedEvent;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.request.WorkflowAdminReassignRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowAdminTerminateRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstancePageQuery;
import io.github.atengk.solid.ext.workflow.resolver.SolidWorkflowAssigneeResolver;
import io.github.atengk.solid.ext.workflow.security.WorkflowFormReadMasker;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceDetailVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowTaskHistoryVO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 审批实例全租户监控排查与管理员特权干预服务（支持受派人停用高亮、完整表单排查及强制改派/终止）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class WorkflowMonitorManageService {

    private final WorkflowTemplate workflowTemplate;
    private final ProcessDefinitionRepository definitionRepository;
    private final ProcessDefinitionVersionRepository versionRepository;
    private final ProcessInstanceRepository instanceRepository;
    private final ExecutionTokenRepository tokenRepository;
    private final WorkflowTaskRepository taskRepository;
    private final TaskHistoryRepository historyRepository;
    private final SolidWorkflowAssigneeResolver assigneeResolver;
    private final WorkflowFormReadMasker formReadMasker;
    private final DomainEventPublisher domainEventPublisher;
    private final WorkflowViewAssembler viewAssembler;

    /**
     * 全租户视角分页检索全部流程实例（支持跨租户超管观察态查验）。
     *
     * @param operator 操作人与租户上下文
     * @param query    分页筛选条件
     * @return 实例分页结果
     */
    public PageResult<WorkflowInstanceVO> pageMonitorInstances(
            WorkflowOperatorContext operator,
            WorkflowInstancePageQuery query
    ) {
        WorkflowInstancePageQuery effective = query != null ? query : new WorkflowInstancePageQuery();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessInstanceQuery engineQuery = new ProcessInstanceQuery();
                engineQuery.setCurrent(effective.safeCurrent());
                engineQuery.setSize(effective.safeSize());
                engineQuery.setSorts(effective.getSorts());
                engineQuery.setProcessKey(WorkflowContextSupport.trimToNull(effective.getProcessKey()));
                engineQuery.setBusinessKey(WorkflowContextSupport.trimToNull(effective.getBusinessKey()));
                engineQuery.setStatus(effective.getStatus());
                engineQuery.setTitleKeyword(WorkflowContextSupport.trimToNull(effective.getTitleKeyword()));
                if (effective.getStarterId() != null) {
                    engineQuery.setStarterId(String.valueOf(effective.getStarterId()));
                }

                PageResult<ProcessInstanceVO> page = workflowTemplate.pageInstances(engineQuery);
                List<String> starterIds = page.getRecords().stream()
                        .map(ProcessInstanceVO::getStarterId)
                        .filter(StringUtils::hasText)
                        .distinct()
                        .toList();
                Map<Long, RecipientUserDTO> activeUsers = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), starterIds);
                return page.map(vo -> viewAssembler.toInstanceVO(
                        vo, null, formReadMasker.maskForMonitor(vo.getFormData()), activeUsers));
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 查看监控全量实例详情（不裁剪 {@code HIDDEN} 表单字段，并标记 {@code PENDING} 受派人失效状态）。
     *
     * @param operator   操作人与租户上下文
     * @param instanceId 流程实例主键
     * @return 监控视图聚合详情
     */
    public WorkflowInstanceDetailVO getMonitorInstanceDetail(WorkflowOperatorContext operator, Long instanceId) {
        if (instanceId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "instanceId 不能为空");
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessInstance instance = instanceRepository.findById(tenantIdStr, instanceId);
                if (instance == null) {
                    throw new WorkflowException(WorkflowResultCode.INSTANCE_NOT_FOUND, "流程实例不存在: " + instanceId);
                }
                ProcessDefinition definition = definitionRepository.findByProcessKey(
                        tenantIdStr, instance.getProcessKey());
                ProcessDefinitionVersion version = versionRepository.findByProcessKeyAndVersion(
                        tenantIdStr, instance.getProcessKey(), instance.getVersionNo());
                List<ExecutionToken> tokens = tokenRepository.listByInstanceId(tenantIdStr, instanceId);
                List<WorkflowTask> tasks = taskRepository.listByInstanceId(tenantIdStr, instanceId);
                List<TaskHistory> rawHistories = historyRepository.listByInstanceId(tenantIdStr, instanceId);
                List<TaskHistoryVO> historyVos = workflowTemplate.listTaskHistories(instanceId);

                Set<String> userIds = collectUserIds(instance, tasks, historyVos);
                Map<Long, RecipientUserDTO> activeUserMap = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), userIds);

                ProcessInstanceVO baseVo = workflowTemplate.getInstance(instanceId);
                Map<String, Object> monitorForm = formReadMasker.maskForMonitor(instance.getFormData());
                String processName = definition != null ? definition.getName()
                        : (version != null ? version.getName() : null);

                List<io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO> pendingTaskVos = tasks.stream()
                        .filter(t -> t != null && t.getStatus() == WorkflowTaskStatus.PENDING)
                        .map(t -> viewAssembler.toTaskVO(t, baseVo, activeUserMap, true))
                        .toList();
                List<WorkflowTaskHistoryVO> historyList = historyVos.stream()
                        .map(h -> viewAssembler.toHistoryVO(h, activeUserMap))
                        .toList();

                return WorkflowInstanceDetailVO.builder()
                        .instance(viewAssembler.toInstanceVO(instance, processName, monitorForm, activeUserMap))
                        .graph(version != null ? version.getGraph() : null)
                        .formSchema(version != null && version.getFormSchema() != null
                                ? version.getFormSchema() : new LinkedHashMap<>())
                        .effectiveFieldPermissions(Collections.emptyMap())
                        .policy(version != null ? version.getPolicy() : null)
                        .nodeStatusMap(viewAssembler.buildNodeStatusMap(
                                instance,
                                version != null ? version.getGraph() : null,
                                tokens,
                                tasks,
                                rawHistories))
                        .histories(historyList)
                        .pendingTasks(pendingTaskVos)
                        .viewMode("MONITOR")
                        .canWithdraw(false)
                        .canResubmit(false)
                        .canIntervene(operator.canIntervene())
                        .build();
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 管理员强制改派未决待办任务（强制要求非空原因说明 {@code 120013}，目标用户须在租户活跃在职 {@code 120009}）。
     *
     * @param operator 操作人与租户上下文
     * @param taskId   待办任务主键
     * @param request  改派目标与原因说明
     * @return 更新后的待办任务视图
     */
    @Transactional(rollbackFor = Exception.class)
    public io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO reassignTask(
            WorkflowOperatorContext operator,
            Long taskId,
            WorkflowAdminReassignRequest request
    ) {
        if (taskId == null || request == null || request.getTargetUserId() == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "taskId 与 targetUserId 不能为空");
        }
        if (!StringUtils.hasText(request.getReason())) {
            throw new BusinessException(ExtWorkflowResultCode.INTERVENE_REASON_REQUIRED);
        }
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                assigneeResolver.assertActiveUsersInTenant(
                        operator.effectiveTenantId(), List.of(request.getTargetUserId()));

                WorkflowTaskVO reassigned = workflowTemplate.reassignTask(ReassignTaskRequest.builder()
                        .taskId(taskId)
                        .targetUserId(String.valueOf(request.getTargetUserId()))
                        .comment(request.getReason().trim())
                        .build());

                ProcessInstanceVO instanceVo = workflowTemplate.getInstance(reassigned.getInstanceId());
                Set<String> userIds = new LinkedHashSet<>();
                if (StringUtils.hasText(reassigned.getAssigneeId())) {
                    userIds.add(reassigned.getAssigneeId());
                }
                if (instanceVo != null && StringUtils.hasText(instanceVo.getStarterId())) {
                    userIds.add(instanceVo.getStarterId());
                }
                Map<Long, RecipientUserDTO> activeUsers = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), userIds);
                return viewAssembler.toTaskVO(reassigned, instanceVo, activeUsers, true);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 管理员强制终止在途或退回中的流程实例（强制要求原因 {@code 120013}，并发布状态变更领域事件）。
     *
     * @param operator   操作人与租户上下文
     * @param instanceId 流程实例主键
     * @param request    强制终止原因说明
     * @return 终止后的流程实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowInstanceVO terminateInstance(
            WorkflowOperatorContext operator,
            Long instanceId,
            WorkflowAdminTerminateRequest request
    ) {
        if (instanceId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "instanceId 不能为空");
        }
        if (request == null || !StringUtils.hasText(request.getReason())) {
            throw new BusinessException(ExtWorkflowResultCode.INTERVENE_REASON_REQUIRED);
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessInstance before = instanceRepository.findById(tenantIdStr, instanceId);
                String previousStatus = before != null && before.getStatus() != null ? before.getStatus().name() : null;

                ProcessInstanceVO terminated = workflowTemplate.terminateInstance(TerminateInstanceRequest.builder()
                        .instanceId(instanceId)
                        .comment(request.getReason().trim())
                        .build());

                publishStatusChanged(operator.effectiveTenantId(), terminated, previousStatus, operator.userId());
                Map<Long, RecipientUserDTO> users = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(),
                        StringUtils.hasText(terminated.getStarterId())
                                ? List.of(terminated.getStarterId()) : Collections.emptyList());
                return viewAssembler.toInstanceVO(
                        terminated, null, formReadMasker.maskForMonitor(terminated.getFormData()), users);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    private void publishStatusChanged(
            Long tenantId,
            ProcessInstanceVO vo,
            String previousStatus,
            Long operatorUserId
    ) {
        if (domainEventPublisher == null || vo == null) {
            return;
        }
        String[] split = WorkflowContextSupport.splitBusinessKey(vo.getBusinessKey());
        ProcessInstanceStatus currentStatus = vo.getStatus();
        domainEventPublisher.publishAfterCommit(WorkflowStatusChangedEvent.builder()
                .tenantId(tenantId)
                .traceId(TraceUtil.getTraceId())
                .instanceId(vo.getId())
                .processKey(vo.getProcessKey())
                .versionNo(vo.getVersionNo())
                .bizType(split[0])
                .bizKey(split[1])
                .previousStatus(previousStatus)
                .currentStatus(currentStatus != null ? currentStatus.name() : null)
                .operatorUserId(operatorUserId)
                .build());
    }

    private static Set<String> collectUserIds(
            ProcessInstance instance,
            List<WorkflowTask> tasks,
            List<TaskHistoryVO> histories
    ) {
        Set<String> userIds = new LinkedHashSet<>();
        if (instance != null && StringUtils.hasText(instance.getStarterId())) {
            userIds.add(instance.getStarterId());
        }
        if (!CollectionUtils.isEmpty(tasks)) {
            for (WorkflowTask task : tasks) {
                if (task != null && StringUtils.hasText(task.getAssigneeId())) {
                    userIds.add(task.getAssigneeId());
                }
            }
        }
        if (!CollectionUtils.isEmpty(histories)) {
            for (TaskHistoryVO history : histories) {
                if (history != null) {
                    if (StringUtils.hasText(history.getOperatorId())) {
                        userIds.add(history.getOperatorId());
                    }
                    if (StringUtils.hasText(history.getTargetUserId())) {
                        userIds.add(history.getTargetUserId());
                    }
                }
            }
        }
        return userIds;
    }
}
