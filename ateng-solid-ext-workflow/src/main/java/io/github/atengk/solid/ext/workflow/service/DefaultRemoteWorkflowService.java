package io.github.atengk.solid.ext.workflow.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.web.trace.TraceUtil;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.model.request.StartProcessRequest;
import io.github.atengk.boot.workflow.model.request.TerminateInstanceRequest;
import io.github.atengk.boot.workflow.model.request.WithdrawProcessRequest;
import io.github.atengk.boot.workflow.model.vo.ProcessInstanceVO;
import io.github.atengk.boot.workflow.model.vo.TaskHistoryVO;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.boot.workflow.template.WorkflowTemplate;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.ext.workflow.api.command.WorkflowRemoteStartCommand;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteHistoryDTO;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteInstanceDTO;
import io.github.atengk.solid.ext.workflow.api.event.WorkflowStatusChangedEvent;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.api.service.RemoteWorkflowService;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentService;
import io.github.atengk.solid.ext.workflow.resolver.SolidWorkflowAssigneeResolver;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;
import io.github.atengk.solid.ext.workflow.support.WorkflowNodePolicySupport;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link RemoteWorkflowService} 默认核心实现：面向对象业务单据提供受租户与权限护栏保护的
 * 发起、查询、撤回、强终及流转历史服务，并在提交后发布 {@link WorkflowStatusChangedEvent}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class DefaultRemoteWorkflowService implements RemoteWorkflowService {

    private final WorkflowTemplate workflowTemplate;
    private final ProcessDefinitionVersionRepository versionRepository;
    private final ProcessInstanceRepository instanceRepository;
    private final WorkflowNodePolicySupport nodePolicySupport;
    private final SolidWorkflowAssigneeResolver assigneeResolver;
    private final WorkflowAttachmentService attachmentService;
    private final DomainEventPublisher domainEventPublisher;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public WorkflowRemoteInstanceDTO startProcess(WorkflowRemoteStartCommand command) {
        if (command == null
                || command.getTenantId() == null
                || command.getStarterUserId() == null
                || command.getStarterUserId() <= 0L
                || !StringUtils.hasText(command.getProcessKey())) {
            throw new BusinessException(
                    ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "远程发起流程必须指定 tenantId、starterUserId 与 processKey");
        }
        Long tenantId = command.getTenantId();
        Long starterUserId = command.getStarterUserId();
        String tenantIdStr = String.valueOf(tenantId);
        String processKey = command.getProcessKey().trim();

        return WorkflowExecutionContextHolder.runWith(tenantId, starterUserId, () -> {
            try {
                // 1. 解析目标发布版本并校验发起资格、自选审批人候选范围及抄送人在职状态
                ProcessDefinitionVersion version = command.getVersionNo() != null
                        ? versionRepository.findByProcessKeyAndVersion(tenantIdStr, processKey, command.getVersionNo())
                        : versionRepository.findLatestByProcessKey(tenantIdStr, processKey);
                if (version != null && version.getGraph() != null) {
                    nodePolicySupport.assertStarterAllowed(tenantId, starterUserId, version.getGraph());
                    assigneeResolver.validateStarterSelectedAssignees(
                            tenantId, version.getGraph(), command.getStarterSelectedAssignees());
                    if (!CollectionUtils.isEmpty(command.getCcUserIds())) {
                        WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
                        if (startNode != null) {
                            nodePolicySupport.assertActionAllowed(startNode, WorkflowActionType.CC);
                        }
                    }
                }
                if (!CollectionUtils.isEmpty(command.getCcUserIds())) {
                    assigneeResolver.assertActiveUsersInTenant(tenantId, command.getCcUserIds());
                }

                // 2. 委托引擎启动流程实例
                List<String> ccStrings = CollectionUtils.isEmpty(command.getCcUserIds())
                        ? Collections.emptyList()
                        : command.getCcUserIds().stream().map(String::valueOf).toList();
                String composedBizKey = WorkflowContextSupport.composeBusinessKey(command.getBizType(), command.getBizKey());
                StartProcessRequest startReq = StartProcessRequest.builder()
                        .processKey(processKey)
                        .versionNo(command.getVersionNo())
                        .businessKey(composedBizKey)
                        .title(WorkflowContextSupport.trimToNull(command.getTitle()))
                        .formData(command.getFormData() != null ? command.getFormData() : new LinkedHashMap<>())
                        .variables(command.getVariables() != null ? command.getVariables() : new LinkedHashMap<>())
                        .starterSelectedAssignees(command.getStarterSelectedAssignees() != null
                                ? command.getStarterSelectedAssignees()
                                : new LinkedHashMap<>())
                        .ccUserIds(ccStrings)
                        .comment(command.getComment())
                        .preventDuplicateActiveBusinessKey(command.getPreventDuplicateActiveBusinessKey())
                        .build();
                ProcessInstanceVO started = workflowTemplate.startProcess(startReq);

                // 3. 绑定草稿附件（如有提交 file-upload，防嫁接）
                if (version != null && !CollectionUtils.isEmpty(command.getFormData()) && attachmentService != null) {
                    WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
                    Map<String, FieldPermission> startPerms = startNode != null && version.getFieldPermissions() != null
                            ? version.getFieldPermissions().get(startNode.getNodeId())
                            : Collections.emptyMap();
                    attachmentService.bindDraftAttachments(
                            tenantId,
                            starterUserId,
                            started.getId(),
                            version.getFormSchema(),
                            startPerms,
                            command.getFormData()
                    );
                }

                // 4. 提交后派发领域状态变更事件
                publishStatusChanged(tenantId, started, null, starterUserId);
                return toRemoteInstanceDTO(started);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    @Override
    public WorkflowRemoteInstanceDTO getInstance(Long tenantId, Long instanceId) {
        if (tenantId == null || instanceId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "tenantId 与 instanceId 不能为空");
        }
        return WorkflowExecutionContextHolder.runWith(tenantId, null, () -> {
            try {
                return toRemoteInstanceDTO(workflowTemplate.getInstance(instanceId));
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public WorkflowRemoteInstanceDTO withdraw(Long tenantId, Long operatorUserId, Long instanceId, String comment) {
        if (tenantId == null || operatorUserId == null || operatorUserId <= 0L || instanceId == null) {
            throw new BusinessException(
                    ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "撤回流程必须提供有效 tenantId、operatorUserId 与 instanceId");
        }
        String tenantIdStr = String.valueOf(tenantId);
        return WorkflowExecutionContextHolder.runWith(tenantId, operatorUserId, () -> {
            try {
                ProcessInstance before = instanceRepository.findById(tenantIdStr, instanceId);
                String previousStatus = before != null && before.getStatus() != null ? before.getStatus().name() : null;
                ProcessInstanceVO after = workflowTemplate.withdraw(WithdrawProcessRequest.builder()
                        .instanceId(instanceId)
                        .comment(comment)
                        .build());
                publishStatusChanged(tenantId, after, previousStatus, operatorUserId);
                return toRemoteInstanceDTO(after);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public WorkflowRemoteInstanceDTO terminate(Long tenantId, Long operatorUserId, Long instanceId, String reason) {
        if (tenantId == null || operatorUserId == null || operatorUserId <= 0L || instanceId == null) {
            throw new BusinessException(
                    ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "终止流程必须提供有效 tenantId、operatorUserId 与 instanceId");
        }
        if (!StringUtils.hasText(reason)) {
            throw new BusinessException(ExtWorkflowResultCode.INTERVENE_REASON_REQUIRED);
        }
        String tenantIdStr = String.valueOf(tenantId);
        return WorkflowExecutionContextHolder.runWith(tenantId, operatorUserId, () -> {
            try {
                ProcessInstance before = instanceRepository.findById(tenantIdStr, instanceId);
                String previousStatus = before != null && before.getStatus() != null ? before.getStatus().name() : null;
                ProcessInstanceVO after = workflowTemplate.terminateInstance(TerminateInstanceRequest.builder()
                        .instanceId(instanceId)
                        .comment(reason.trim())
                        .build());
                publishStatusChanged(tenantId, after, previousStatus, operatorUserId);
                return toRemoteInstanceDTO(after);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    @Override
    public List<WorkflowRemoteHistoryDTO> listTaskHistories(Long tenantId, Long instanceId) {
        if (tenantId == null || instanceId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "tenantId 与 instanceId 不能为空");
        }
        return WorkflowExecutionContextHolder.runWith(tenantId, null, () -> {
            try {
                List<TaskHistoryVO> histories = workflowTemplate.listTaskHistories(instanceId);
                if (CollectionUtils.isEmpty(histories)) {
                    return Collections.emptyList();
                }
                return histories.stream().map(DefaultRemoteWorkflowService::toRemoteHistoryDTO).toList();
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

    private static WorkflowRemoteInstanceDTO toRemoteInstanceDTO(ProcessInstanceVO vo) {
        if (vo == null) {
            return null;
        }
        String[] split = WorkflowContextSupport.splitBusinessKey(vo.getBusinessKey());
        return WorkflowRemoteInstanceDTO.builder()
                .id(vo.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(vo.getTenantId()))
                .processDefId(vo.getProcessDefId())
                .processKey(vo.getProcessKey())
                .versionNo(vo.getVersionNo())
                .bizType(split[0])
                .bizKey(split[1])
                .businessKey(vo.getBusinessKey())
                .title(vo.getTitle())
                .starterUserId(WorkflowContextSupport.parsePositiveLong(vo.getStarterId()))
                .status(vo.getStatus() != null ? vo.getStatus().name() : null)
                .formData(vo.getFormData() != null ? vo.getFormData() : new LinkedHashMap<>())
                .variables(vo.getVariables() != null ? vo.getVariables() : new LinkedHashMap<>())
                .startTime(vo.getStartTime())
                .endTime(vo.getEndTime())
                .build();
    }

    private static WorkflowRemoteHistoryDTO toRemoteHistoryDTO(TaskHistoryVO vo) {
        return WorkflowRemoteHistoryDTO.builder()
                .id(vo.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(vo.getTenantId()))
                .instanceId(vo.getInstanceId())
                .taskId(vo.getTaskId())
                .nodeId(vo.getNodeId())
                .nodeName(vo.getNodeName())
                .actionType(vo.getActionType() != null ? vo.getActionType().name() : null)
                .operatorUserId(WorkflowContextSupport.parsePositiveLong(vo.getOperatorId()))
                .targetUserId(WorkflowContextSupport.parsePositiveLong(vo.getTargetUserId()))
                .targetNodeId(vo.getTargetNodeId())
                .comment(vo.getComment())
                .operateTime(vo.getOperateTime())
                .build();
    }
}
