package io.github.atengk.solid.ext.workflow.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.web.trace.TraceUtil;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.enums.ProcessDefinitionStatus;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.WithdrawPolicy;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import io.github.atengk.boot.workflow.enums.WorkflowTaskStatus;
import io.github.atengk.boot.workflow.exception.WorkflowException;
import io.github.atengk.boot.workflow.exception.WorkflowResultCode;
import io.github.atengk.boot.workflow.model.domain.ExecutionToken;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinition;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.TaskHistory;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.model.request.ApproveTaskRequest;
import io.github.atengk.boot.workflow.model.request.CcProcessRequest;
import io.github.atengk.boot.workflow.model.request.CcRecordQuery;
import io.github.atengk.boot.workflow.model.request.ProcessDefinitionQuery;
import io.github.atengk.boot.workflow.model.request.ProcessInstanceQuery;
import io.github.atengk.boot.workflow.model.request.RejectTaskRequest;
import io.github.atengk.boot.workflow.model.request.ResubmitProcessRequest;
import io.github.atengk.boot.workflow.model.request.ReturnTaskRequest;
import io.github.atengk.boot.workflow.model.request.StartProcessRequest;
import io.github.atengk.boot.workflow.model.request.TransferTaskRequest;
import io.github.atengk.boot.workflow.model.request.WithdrawProcessRequest;
import io.github.atengk.boot.workflow.model.request.WorkflowTaskQuery;
import io.github.atengk.boot.workflow.model.vo.CcRecordVO;
import io.github.atengk.boot.workflow.model.vo.ProcessDefinitionVO;
import io.github.atengk.boot.workflow.model.vo.ProcessInstanceVO;
import io.github.atengk.boot.workflow.model.vo.ReturnableNodeVO;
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
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentService;
import io.github.atengk.solid.ext.workflow.request.WorkflowApproveTaskRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowCcPageQuery;
import io.github.atengk.solid.ext.workflow.request.WorkflowCcProcessRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstancePageQuery;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstanceResubmitRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstanceStartRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstanceWithdrawRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowRejectTaskRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowReturnTaskRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowTaskPageQuery;
import io.github.atengk.solid.ext.workflow.request.WorkflowTransferTaskRequest;
import io.github.atengk.solid.ext.workflow.resolver.SolidWorkflowAssigneeResolver;
import io.github.atengk.solid.ext.workflow.security.WorkflowFormReadMasker;
import io.github.atengk.solid.ext.workflow.security.WorkflowInstanceAccessGuard;
import io.github.atengk.solid.ext.workflow.security.WorkflowParticipantView;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;
import io.github.atengk.solid.ext.workflow.support.WorkflowNodePolicySupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowAvailableDefinitionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowCcRecordVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceDetailVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowReturnableNodeVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowTaskDetailVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowTaskHistoryVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowWorkbenchCountsVO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 审批工作流个人发起、我的审批工作台、待办办理、抄送收件与安全仲裁核心服务。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class WorkflowRuntimeService {

    private static final int AVAILABLE_DEF_SCAN_SIZE = 200;

    private final WorkflowTemplate workflowTemplate;
    private final ProcessDefinitionRepository definitionRepository;
    private final ProcessDefinitionVersionRepository versionRepository;
    private final ProcessInstanceRepository instanceRepository;
    private final ExecutionTokenRepository tokenRepository;
    private final WorkflowTaskRepository taskRepository;
    private final TaskHistoryRepository historyRepository;
    private final WorkflowNodePolicySupport nodePolicySupport;
    private final SolidWorkflowAssigneeResolver assigneeResolver;
    private final WorkflowInstanceAccessGuard accessGuard;
    private final WorkflowFormReadMasker formReadMasker;
    private final WorkflowAttachmentService attachmentService;
    private final DomainEventPublisher domainEventPublisher;
    private final WorkflowViewAssembler viewAssembler;

    /**
     * 列出当前登录用户在当前工作租户下已发布且命中 {@code START} 节点发起范围策略的可用流程。
     *
     * @param operator 操作人与租户上下文
     * @return 可用流程定义列表
     */
    public List<WorkflowAvailableDefinitionVO> listAvailableDefinitions(WorkflowOperatorContext operator) {
        if (operator.isCrossTenantObservation()) {
            return Collections.emptyList();
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            List<WorkflowAvailableDefinitionVO> available = new ArrayList<>();
            long pageNum = 1L;
            while (true) {
                ProcessDefinitionQuery query = new ProcessDefinitionQuery();
                query.setStatus(ProcessDefinitionStatus.PUBLISHED);
                query.setCurrent(pageNum);
                query.setSize(AVAILABLE_DEF_SCAN_SIZE);
                PageResult<ProcessDefinitionVO> page = workflowTemplate.pageDefinitions(query);
                List<ProcessDefinitionVO> records = page != null ? page.getRecords() : Collections.emptyList();
                if (CollectionUtils.isEmpty(records)) {
                    break;
                }
                for (ProcessDefinitionVO def : records) {
                    if (def == null || def.getPublishedVersion() == null) {
                        continue;
                    }
                    ProcessDefinitionVersion version = versionRepository.findByProcessKeyAndVersion(
                            tenantIdStr, def.getProcessKey(), def.getPublishedVersion());
                    if (version == null || version.getGraph() == null) {
                        continue;
                    }
                    if (!nodePolicySupport.isStarterAllowed(
                            operator.effectiveTenantId(), operator.userId(), version.getGraph())) {
                        continue;
                    }
                    WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
                    Map<String, FieldPermission> startPerms = filterOutHiddenPermissions(
                            startNode != null && version.getFieldPermissions() != null
                                    ? version.getFieldPermissions().get(startNode.getNodeId())
                                    : Collections.emptyMap());
                    available.add(WorkflowAvailableDefinitionVO.builder()
                            .processKey(version.getProcessKey())
                            .name(version.getName())
                            .category(version.getCategory())
                            .categoryLabel(WorkflowViewAssembler.resolveCategoryLabel(version.getCategory()))
                            .versionNo(version.getVersionNo())
                            .graph(version.getGraph())
                            .formSchema(version.getFormSchema() != null ? version.getFormSchema() : new LinkedHashMap<>())
                            .startFieldPermissions(startPerms)
                            .policy(version.getPolicy())
                            .starterSelectableNodes(viewAssembler.extractStarterSelectableNodes(version.getGraph()))
                            .build());
                }
                if (records.size() < AVAILABLE_DEF_SCAN_SIZE) {
                    break;
                }
                pageNum++;
            }
            return available;
        });
    }

    /**
     * 发起新的审批流程实例（严格拦截跨租户观察态、发起范围、自选审批人越界与附件 {@code DRAFT -> BOUND} 防嫁接）。
     *
     * @param operator 操作人与租户上下文
     * @param request  发起申请参数
     * @return 新创建的流程实例摘要视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowInstanceVO startProcess(WorkflowOperatorContext operator, WorkflowInstanceStartRequest request) {
        operator.assertNotObservationForPersonalAction();
        String tenantIdStr = operator.effectiveTenantIdStr();
        String processKey = request.getProcessKey().trim();

        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                // 1. 解析生效版本并强校验发起范围、自选候选池、发起附带抄送开关及人员在职状态
                ProcessDefinitionVersion version = resolveTargetVersion(tenantIdStr, processKey, request.getVersionNo());
                if (version != null && version.getGraph() != null) {
                    nodePolicySupport.assertStarterAllowed(
                            operator.effectiveTenantId(), operator.userId(), version.getGraph());
                    assigneeResolver.validateStarterSelectedAssignees(
                            operator.effectiveTenantId(), version.getGraph(), request.getStarterSelectedAssignees());
                    if (!CollectionUtils.isEmpty(request.getCcUserIds())) {
                        WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
                        if (startNode != null) {
                            nodePolicySupport.assertActionAllowed(startNode, WorkflowActionType.CC);
                        }
                    }
                }
                if (!CollectionUtils.isEmpty(request.getCcUserIds())) {
                    assigneeResolver.assertActiveUsersInTenant(operator.effectiveTenantId(), request.getCcUserIds());
                }

                // 2. 启动流程实例
                String businessKey = StringUtils.hasText(request.getBusinessKey())
                        ? request.getBusinessKey().trim()
                        : WorkflowContextSupport.composeBusinessKey(request.getBizType(), request.getBizKey());
                List<String> ccStrings = toUserIdStrings(request.getCcUserIds());
                StartProcessRequest engineReq = StartProcessRequest.builder()
                        .processKey(processKey)
                        .versionNo(request.getVersionNo())
                        .businessKey(businessKey)
                        .title(WorkflowContextSupport.trimToNull(request.getTitle()))
                        .formData(request.getFormData() != null ? request.getFormData() : new LinkedHashMap<>())
                        .variables(request.getVariables() != null ? request.getVariables() : new LinkedHashMap<>())
                        .starterSelectedAssignees(request.getStarterSelectedAssignees() != null
                                ? request.getStarterSelectedAssignees() : new LinkedHashMap<>())
                        .ccUserIds(ccStrings)
                        .comment(WorkflowContextSupport.trimToNull(request.getComment()))
                        .preventDuplicateActiveBusinessKey(request.getPreventDuplicateActiveBusinessKey())
                        .build();
                ProcessInstanceVO started = workflowTemplate.startProcess(engineReq);

                // 3. 绑定 START 节点可写审批附件（CAS 防嫁接）
                if (version != null && !CollectionUtils.isEmpty(request.getFormData())) {
                    WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
                    Map<String, FieldPermission> startPerms = startNode != null && version.getFieldPermissions() != null
                            ? version.getFieldPermissions().get(startNode.getNodeId())
                            : Collections.emptyMap();
                    attachmentService.bindDraftAttachments(
                            operator.effectiveTenantId(),
                            operator.userId(),
                            started.getId(),
                            version.getFormSchema(),
                            startPerms,
                            request.getFormData()
                    );
                }

                // 4. 提交后发布跨模块状态变更领域事件
                publishStatusChanged(operator.effectiveTenantId(), started, null, operator.userId());
                Map<Long, RecipientUserDTO> userMap = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), List.of(operator.userIdStr()));
                String processName = version != null ? version.getName() : null;
                return viewAssembler.toInstanceVO(started, processName, started.getFormData(), userMap);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 发起人修改并重新提交已退回至发起节点的流程实例（拦截跨租户观察态并校验自选候选人及附件绑定）。
     *
     * @param operator   操作人与租户上下文
     * @param instanceId 流程实例主键
     * @param request    重提表单与附言参数
     * @return 更新后的流程实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowInstanceVO resubmitProcess(
            WorkflowOperatorContext operator,
            Long instanceId,
            WorkflowInstanceResubmitRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        if (instanceId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "instanceId 不能为空");
        }
        WorkflowInstanceResubmitRequest req = request != null ? request : new WorkflowInstanceResubmitRequest();
        String tenantIdStr = operator.effectiveTenantIdStr();

        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessInstance before = instanceRepository.findById(tenantIdStr, instanceId);
                String previousStatus = before != null && before.getStatus() != null ? before.getStatus().name() : null;
                ProcessDefinitionVersion version = before != null
                        ? versionRepository.findByProcessKeyAndVersion(tenantIdStr, before.getProcessKey(), before.getVersionNo())
                        : null;

                if (version != null && version.getGraph() != null) {
                    assigneeResolver.validateStarterSelectedAssignees(
                            operator.effectiveTenantId(), version.getGraph(), req.getStarterSelectedAssignees());
                    if (!CollectionUtils.isEmpty(req.getCcUserIds())) {
                        WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
                        if (startNode != null) {
                            nodePolicySupport.assertActionAllowed(startNode, WorkflowActionType.CC);
                        }
                    }
                }
                if (!CollectionUtils.isEmpty(req.getCcUserIds())) {
                    assigneeResolver.assertActiveUsersInTenant(operator.effectiveTenantId(), req.getCcUserIds());
                }

                ProcessInstanceVO after = workflowTemplate.resubmit(ResubmitProcessRequest.builder()
                        .instanceId(instanceId)
                        .formData(req.getFormData() != null ? req.getFormData() : new LinkedHashMap<>())
                        .variables(req.getVariables() != null ? req.getVariables() : new LinkedHashMap<>())
                        .starterSelectedAssignees(req.getStarterSelectedAssignees() != null
                                ? req.getStarterSelectedAssignees() : new LinkedHashMap<>())
                        .ccUserIds(toUserIdStrings(req.getCcUserIds()))
                        .comment(WorkflowContextSupport.trimToNull(req.getComment()))
                        .build());

                if (version != null && !CollectionUtils.isEmpty(req.getFormData())) {
                    WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
                    Map<String, FieldPermission> startPerms = startNode != null && version.getFieldPermissions() != null
                            ? version.getFieldPermissions().get(startNode.getNodeId())
                            : Collections.emptyMap();
                    attachmentService.bindDraftAttachments(
                            operator.effectiveTenantId(),
                            operator.userId(),
                            after.getId(),
                            version.getFormSchema(),
                            startPerms,
                            req.getFormData()
                    );
                }

                publishStatusChanged(operator.effectiveTenantId(), after, previousStatus, operator.userId());
                Map<Long, RecipientUserDTO> userMap = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), List.of(operator.userIdStr()));
                String processName = version != null ? version.getName() : null;
                return viewAssembler.toInstanceVO(after, processName, after.getFormData(), userMap);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 发起人主动撤回尚未受限流转的在途流程实例。
     *
     * @param operator   操作人与租户上下文
     * @param instanceId 流程实例主键
     * @param request    撤回说明参数
     * @return 更新后的流程实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowInstanceVO withdrawProcess(
            WorkflowOperatorContext operator,
            Long instanceId,
            WorkflowInstanceWithdrawRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        if (instanceId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "instanceId 不能为空");
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessInstance before = instanceRepository.findById(tenantIdStr, instanceId);
                String previousStatus = before != null && before.getStatus() != null ? before.getStatus().name() : null;

                ProcessInstanceVO after = workflowTemplate.withdraw(WithdrawProcessRequest.builder()
                        .instanceId(instanceId)
                        .comment(request != null ? WorkflowContextSupport.trimToNull(request.getComment()) : null)
                        .build());

                publishStatusChanged(operator.effectiveTenantId(), after, previousStatus, operator.userId());
                Map<Long, RecipientUserDTO> userMap = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), List.of(operator.userIdStr()));
                return viewAssembler.toInstanceVO(after, null, Collections.emptyMap(), userMap);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 分页查询当前用户个人发起的流程实例列表。
     *
     * @param operator 操作人与租户上下文
     * @param query    分页筛选条件
     * @return 我发起的流程分页结果
     */
    public PageResult<WorkflowInstanceVO> pageMyStartedInstances(
            WorkflowOperatorContext operator,
            WorkflowInstancePageQuery query
    ) {
        WorkflowInstancePageQuery effective = query != null ? query : new WorkflowInstancePageQuery();
        String tenantIdStr = operator.effectiveTenantIdStr();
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
                engineQuery.setStarterId(operator.userIdStr());

                PageResult<ProcessInstanceVO> page = workflowTemplate.pageInstances(engineQuery);
                Map<Long, RecipientUserDTO> userMap = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), List.of(operator.userIdStr()));
                Map<String, ProcessDefinitionVersion> versionCache = new HashMap<>();

                return page.map(vo -> {
                    ProcessDefinitionVersion ver = getCachedVersion(tenantIdStr, vo.getProcessKey(), vo.getVersionNo(), versionCache);
                    WorkflowNode startNode = ver != null ? WorkflowNodePolicySupport.findStartNode(ver.getGraph()) : null;
                    WorkflowParticipantView participant = new WorkflowParticipantView(
                            true,
                            startNode != null ? Set.of(startNode.getNodeId()) : Collections.emptySet(),
                            Collections.emptySet(),
                            false
                    );
                    Map<String, Object> maskedForm = formReadMasker.maskForPersonalInstance(
                            ver, participant, vo.getFormData());
                    return viewAssembler.toInstanceVO(vo, ver != null ? ver.getName() : null, maskedForm, userMap);
                });
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 个人参与人视角查看流程实例详情（严防 IDOR 越权，并按参与节点权限并集剥离 {@code HIDDEN} 字段）。
     *
     * @param operator   操作人与租户上下文
     * @param instanceId 流程实例主键
     * @return 个人视角实例聚合详情
     */
    public WorkflowInstanceDetailVO getPersonalInstanceDetail(WorkflowOperatorContext operator, Long instanceId) {
        if (instanceId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "instanceId 不能为空");
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessInstance instance = instanceRepository.findById(tenantIdStr, instanceId);
                ProcessDefinitionVersion version = instance != null
                        ? versionRepository.findByProcessKeyAndVersion(
                                tenantIdStr, instance.getProcessKey(), instance.getVersionNo())
                        : null;
                WorkflowParticipantView participation = accessGuard.assertCanAccessInstance(
                        tenantIdStr, instance, version, operator.userId(), operator.canMonitor());

                ProcessDefinition def = definitionRepository.findByProcessKey(tenantIdStr, instance.getProcessKey());
                List<ExecutionToken> tokens = tokenRepository.listByInstanceId(tenantIdStr, instanceId);
                List<WorkflowTask> tasks = taskRepository.listByInstanceId(tenantIdStr, instanceId);
                List<TaskHistory> rawHistories = historyRepository.listByInstanceId(tenantIdStr, instanceId);
                List<TaskHistoryVO> historyVos = workflowTemplate.listTaskHistories(instanceId);

                Set<String> userIds = collectUserIds(instance, tasks, historyVos);
                Map<Long, RecipientUserDTO> activeUsers = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), userIds);

                Map<String, FieldPermission> effectivePerms = filterOutHiddenPermissions(
                        formReadMasker.computePersonalEffectivePermissions(version, participation));
                Map<String, Object> maskedForm = formReadMasker.maskForPersonalInstance(
                        version, participation, instance.getFormData());
                ProcessInstanceVO baseVo = workflowTemplate.getInstance(instanceId);

                String processName = def != null ? def.getName() : (version != null ? version.getName() : null);
                List<io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO> pendingTaskVos = tasks.stream()
                        .filter(t -> t != null && t.getStatus() == WorkflowTaskStatus.PENDING)
                        .map(t -> viewAssembler.toTaskVO(t, baseVo, activeUsers, false))
                        .toList();
                List<WorkflowTaskHistoryVO> historyList = historyVos.stream()
                        .map(h -> viewAssembler.toHistoryVO(h, activeUsers))
                        .toList();

                boolean isStarter = participation.starter();
                boolean canWithdraw = isStarter
                        && !operator.isCrossTenantObservation()
                        && instance.getStatus() == ProcessInstanceStatus.RUNNING
                        && canStarterWithdraw(version, tasks);
                boolean canResubmit = isStarter
                        && !operator.isCrossTenantObservation()
                        && instance.getStatus() == ProcessInstanceStatus.RETURNED;

                return WorkflowInstanceDetailVO.builder()
                        .instance(viewAssembler.toInstanceVO(instance, processName, maskedForm, activeUsers))
                        .graph(version != null ? version.getGraph() : null)
                        .formSchema(version != null && version.getFormSchema() != null
                                ? version.getFormSchema() : new LinkedHashMap<>())
                        .effectiveFieldPermissions(effectivePerms)
                        .policy(version != null ? version.getPolicy() : null)
                        .nodeStatusMap(viewAssembler.buildNodeStatusMap(
                                instance,
                                version != null ? version.getGraph() : null,
                                tokens,
                                tasks,
                                rawHistories))
                        .histories(historyList)
                        .pendingTasks(pendingTaskVos)
                        .viewMode("PERSONAL")
                        .canWithdraw(canWithdraw)
                        .canResubmit(canResubmit)
                        .canIntervene(false)
                        .starterSelectableNodes(canResubmit && version != null
                                ? viewAssembler.extractStarterSelectableNodes(version.getGraph())
                                : Collections.emptyList())
                        .build();
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 分页查询当前用户「待我审批」任务列表。
     *
     * @param operator 操作人与租户上下文
     * @param query    分页筛选条件
     * @return 待办任务分页列表
     */
    public PageResult<io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO> pageTodoTasks(
            WorkflowOperatorContext operator,
            WorkflowTaskPageQuery query
    ) {
        return pageTasksInternal(operator, query, true);
    }

    /**
     * 分页查询当前用户「我已审批」历史办理任务列表。
     *
     * @param operator 操作人与租户上下文
     * @param query    分页筛选条件
     * @return 已办任务分页列表
     */
    public PageResult<io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO> pageDoneTasks(
            WorkflowOperatorContext operator,
            WorkflowTaskPageQuery query
    ) {
        return pageTasksInternal(operator, query, false);
    }

    /**
     * 统计我的审批工作台待办、未读抄送与退回重提徽标数量。
     *
     * @param operator 操作人与租户上下文
     * @return 工作台数量统计摘要
     */
    public WorkflowWorkbenchCountsVO getWorkbenchCounts(WorkflowOperatorContext operator) {
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                WorkflowTaskQuery todoQuery = new WorkflowTaskQuery();
                todoQuery.setAssigneeId(operator.userIdStr());
                todoQuery.setStatus(WorkflowTaskStatus.PENDING);
                todoQuery.setCurrent(1L);
                todoQuery.setSize(1L);
                PageResult<WorkflowTaskVO> todoPage = workflowTemplate.pageTodoTasks(todoQuery);

                long unreadCcCount = workflowTemplate.countUnreadCc();

                ProcessInstanceQuery returnedQuery = new ProcessInstanceQuery();
                returnedQuery.setStarterId(operator.userIdStr());
                returnedQuery.setStatus(ProcessInstanceStatus.RETURNED);
                returnedQuery.setCurrent(1L);
                returnedQuery.setSize(1L);
                PageResult<ProcessInstanceVO> returnedPage = workflowTemplate.pageInstances(returnedQuery);

                return WorkflowWorkbenchCountsVO.builder()
                        .todoCount(todoPage != null ? todoPage.getTotal() : 0L)
                        .unreadCcCount(unreadCcCount)
                        .returnedCount(returnedPage != null ? returnedPage.getTotal() : 0L)
                        .build();
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 查看待办/已办任务办理详情（校验任务归属当前操作人，按该节点精确剥离 {@code HIDDEN} 表单字段并给出动作策略）。
     *
     * @param operator 操作人与租户上下文
     * @param taskId   任务主键
     * @return 任务办理聚合详情
     */
    public WorkflowTaskDetailVO getTaskDetail(WorkflowOperatorContext operator, Long taskId) {
        if (taskId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "taskId 不能为空");
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                WorkflowTask task = taskRepository.findById(tenantIdStr, taskId);
                if (task == null) {
                    throw new WorkflowException(WorkflowResultCode.TASK_NOT_FOUND, "审批任务不存在: " + taskId);
                }
                if (!Objects.equals(operator.userIdStr(), task.getAssigneeId())) {
                    throw new BusinessException(ExtWorkflowResultCode.TASK_OPERATOR_NOT_MATCH);
                }

                ProcessInstance instance = instanceRepository.findById(tenantIdStr, task.getInstanceId());
                if (instance == null) {
                    throw new WorkflowException(WorkflowResultCode.INSTANCE_NOT_FOUND, "流程实例不存在: " + task.getInstanceId());
                }
                ProcessDefinition def = definitionRepository.findByProcessKey(tenantIdStr, instance.getProcessKey());
                ProcessDefinitionVersion version = versionRepository.findByProcessKeyAndVersion(
                        tenantIdStr, instance.getProcessKey(), instance.getVersionNo());
                List<ExecutionToken> tokens = tokenRepository.listByInstanceId(tenantIdStr, instance.getId());
                List<WorkflowTask> tasks = taskRepository.listByInstanceId(tenantIdStr, instance.getId());
                List<TaskHistory> rawHistories = historyRepository.listByInstanceId(tenantIdStr, instance.getId());
                List<TaskHistoryVO> historyVos = workflowTemplate.listTaskHistories(instance.getId());

                Set<String> userIds = collectUserIds(instance, tasks, historyVos);
                Map<Long, RecipientUserDTO> activeUsers = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), userIds);

                Map<String, FieldPermission> nodePerms = formReadMasker.resolveTaskPermissions(version, task.getNodeId());
                Map<String, Object> visibleForm = formReadMasker.maskForTask(
                        version, task.getNodeId(), instance.getFormData());
                ProcessInstanceVO baseInstanceVo = workflowTemplate.getInstance(instance.getId());

                WorkflowNode node = version != null && version.getGraph() != null
                        ? WorkflowNodePolicySupport.findNodeById(version.getGraph(), task.getNodeId())
                        : null;
                WorkflowNodePolicySupport.WorkflowNodeActionPolicy actionPolicy =
                        WorkflowNodePolicySupport.parseActionPolicy(node);
                boolean pending = task.getStatus() == WorkflowTaskStatus.PENDING && !operator.isCrossTenantObservation();
                WorkflowTaskDetailVO.TaskAvailableActionsVO availableActions =
                        WorkflowTaskDetailVO.TaskAvailableActionsVO.builder()
                                .approve(pending)
                                .reject(pending && actionPolicy.allowReject())
                                .returnTask(pending && actionPolicy.allowReturn())
                                .transfer(pending && actionPolicy.allowTransfer())
                                .cc(pending && actionPolicy.allowCc())
                                .returnScope(actionPolicy.returnScope().name())
                                .build();

                String processName = def != null ? def.getName() : (version != null ? version.getName() : null);
                List<WorkflowTaskHistoryVO> historyList = historyVos.stream()
                        .map(h -> viewAssembler.toHistoryVO(h, activeUsers))
                        .toList();

                boolean quickApproveAllowed = pending && !WorkflowFormReadMasker.hasEffectiveRequiredFields(nodePerms);
                return WorkflowTaskDetailVO.builder()
                        .task(viewAssembler.toTaskVO(task, baseInstanceVo, activeUsers, false, quickApproveAllowed))
                        .instance(viewAssembler.toInstanceVO(instance, processName, visibleForm, activeUsers))
                        .graph(version != null ? version.getGraph() : null)
                        .formSchema(version != null && version.getFormSchema() != null
                                ? version.getFormSchema() : new LinkedHashMap<>())
                        .fieldPermissions(filterOutHiddenPermissions(nodePerms))
                        .nodeStatusMap(viewAssembler.buildNodeStatusMap(
                                instance,
                                version != null ? version.getGraph() : null,
                                tokens,
                                tasks,
                                rawHistories))
                        .histories(historyList)
                        .availableActions(availableActions)
                        .build();
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 审批同意通过待办任务（拦截观察态、校验附带抄送策略与在职人员并防嫁接绑定节点新增上传附件）。
     *
     * @param operator 操作人与租户上下文
     * @param taskId   待办任务主键
     * @param request  审批意见与可选编辑表单数据
     * @return 更新后的流程实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowInstanceVO approveTask(
            WorkflowOperatorContext operator,
            Long taskId,
            WorkflowApproveTaskRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        if (taskId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "taskId 不能为空");
        }
        WorkflowApproveTaskRequest req = request != null ? request : new WorkflowApproveTaskRequest();
        String tenantIdStr = operator.effectiveTenantIdStr();

        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                WorkflowTask task = requireOwnedTask(tenantIdStr, taskId, operator.userIdStr());
                ProcessInstance before = instanceRepository.findById(tenantIdStr, task.getInstanceId());
                String previousStatus = before != null && before.getStatus() != null ? before.getStatus().name() : null;
                ProcessDefinitionVersion version = before != null
                        ? versionRepository.findByProcessKeyAndVersion(
                                tenantIdStr, before.getProcessKey(), before.getVersionNo())
                        : null;
                WorkflowNode currentNode = resolveTaskNode(version, task);

                if (!CollectionUtils.isEmpty(req.getCcUserIds())) {
                    if (currentNode != null) {
                        nodePolicySupport.assertActionAllowed(currentNode, WorkflowActionType.CC);
                    }
                    assigneeResolver.assertActiveUsersInTenant(operator.effectiveTenantId(), req.getCcUserIds());
                }

                ProcessInstanceVO after = workflowTemplate.approveTask(ApproveTaskRequest.builder()
                        .taskId(taskId)
                        .comment(WorkflowContextSupport.trimToNull(req.getComment()))
                        .formData(req.getFormData() != null ? req.getFormData() : new LinkedHashMap<>())
                        .ccUserIds(toUserIdStrings(req.getCcUserIds()))
                        .build());

                if (version != null && !CollectionUtils.isEmpty(req.getFormData())) {
                    Map<String, FieldPermission> nodePerms = formReadMasker.resolveTaskPermissions(version, task.getNodeId());
                    attachmentService.bindDraftAttachments(
                            operator.effectiveTenantId(),
                            operator.userId(),
                            after.getId(),
                            version.getFormSchema(),
                            nodePerms,
                            req.getFormData()
                    );
                }

                publishStatusChangedIfChanged(operator.effectiveTenantId(), after, previousStatus, operator.userId());
                Map<Long, RecipientUserDTO> userMap = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(),
                        StringUtils.hasText(after.getStarterId()) ? List.of(after.getStarterId()) : Collections.emptyList());
                Map<String, Object> maskedForm = formReadMasker.maskForTask(version, task.getNodeId(), after.getFormData());
                return viewAssembler.toInstanceVO(after, version != null ? version.getName() : null, maskedForm, userMap);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 驳回终止流程审批待办（严格校验节点 {@code allowReject} 策略及附带抄送）。
     *
     * @param operator 操作人与租户上下文
     * @param taskId   待办任务主键
     * @param request  驳回意见与附带抄送人列表
     * @return 更新后的流程实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowInstanceVO rejectTask(
            WorkflowOperatorContext operator,
            Long taskId,
            WorkflowRejectTaskRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        if (taskId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "taskId 不能为空");
        }
        WorkflowRejectTaskRequest req = request != null ? request : new WorkflowRejectTaskRequest();
        String tenantIdStr = operator.effectiveTenantIdStr();

        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                WorkflowTask task = requireOwnedTask(tenantIdStr, taskId, operator.userIdStr());
                ProcessInstance before = instanceRepository.findById(tenantIdStr, task.getInstanceId());
                String previousStatus = before != null && before.getStatus() != null ? before.getStatus().name() : null;
                ProcessDefinitionVersion version = before != null
                        ? versionRepository.findByProcessKeyAndVersion(
                                tenantIdStr, before.getProcessKey(), before.getVersionNo())
                        : null;
                WorkflowNode currentNode = resolveTaskNode(version, task);

                if (currentNode != null) {
                    nodePolicySupport.assertActionAllowed(currentNode, WorkflowActionType.REJECT);
                }
                if (!CollectionUtils.isEmpty(req.getCcUserIds())) {
                    if (currentNode != null) {
                        nodePolicySupport.assertActionAllowed(currentNode, WorkflowActionType.CC);
                    }
                    assigneeResolver.assertActiveUsersInTenant(operator.effectiveTenantId(), req.getCcUserIds());
                }

                ProcessInstanceVO after = workflowTemplate.rejectTask(RejectTaskRequest.builder()
                        .taskId(taskId)
                        .comment(WorkflowContextSupport.trimToNull(req.getComment()))
                        .ccUserIds(toUserIdStrings(req.getCcUserIds()))
                        .build());

                publishStatusChanged(operator.effectiveTenantId(), after, previousStatus, operator.userId());
                Map<Long, RecipientUserDTO> userMap = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(),
                        StringUtils.hasText(after.getStarterId()) ? List.of(after.getStarterId()) : Collections.emptyList());
                Map<String, Object> maskedForm = formReadMasker.maskForTask(version, task.getNodeId(), after.getFormData());
                return viewAssembler.toInstanceVO(after, version != null ? version.getName() : null, maskedForm, userMap);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 查询受节点策略 {@code allowReturn} 与 {@code returnScope} 过滤后的合法可退回目标节点列表。
     *
     * @param operator 操作人与租户上下文
     * @param taskId   待办任务主键
     * @return 可退回节点列表
     */
    public List<WorkflowReturnableNodeVO> getReturnableNodes(WorkflowOperatorContext operator, Long taskId) {
        if (taskId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "taskId 不能为空");
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                WorkflowTask task = requireOwnedTask(tenantIdStr, taskId, operator.userIdStr());
                ProcessInstance instance = instanceRepository.findById(tenantIdStr, task.getInstanceId());
                ProcessDefinitionVersion version = instance != null
                        ? versionRepository.findByProcessKeyAndVersion(
                                tenantIdStr, instance.getProcessKey(), instance.getVersionNo())
                        : null;
                WorkflowNode currentNode = resolveTaskNode(version, task);
                List<ReturnableNodeVO> engineNodes = workflowTemplate.getReturnableNodes(taskId);
                List<TaskHistory> histories = historyRepository.listByInstanceId(tenantIdStr, task.getInstanceId());
                List<ReturnableNodeVO> filtered = nodePolicySupport.filterReturnableNodes(
                        currentNode, engineNodes, histories);
                return filtered.stream()
                        .map(n -> WorkflowReturnableNodeVO.builder()
                                .nodeId(n.getNodeId())
                                .nodeName(n.getNodeName())
                                .nodeType(n.getNodeType())
                                .build())
                        .toList();
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 退回至指定前置审批节点或 {@code START} 节点（强校验目标节点是否在节点退回策略允许列表内）。
     *
     * @param operator 操作人与租户上下文
     * @param taskId   待办任务主键
     * @param request  退回目标节点与意见参数
     * @return 更新后的流程实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowInstanceVO returnTask(
            WorkflowOperatorContext operator,
            Long taskId,
            WorkflowReturnTaskRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        if (taskId == null || request == null || !StringUtils.hasText(request.getTargetNodeId())) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "taskId 与 targetNodeId 不能为空");
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                WorkflowTask task = requireOwnedTask(tenantIdStr, taskId, operator.userIdStr());
                ProcessInstance before = instanceRepository.findById(tenantIdStr, task.getInstanceId());
                String previousStatus = before != null && before.getStatus() != null ? before.getStatus().name() : null;
                ProcessDefinitionVersion version = before != null
                        ? versionRepository.findByProcessKeyAndVersion(
                                tenantIdStr, before.getProcessKey(), before.getVersionNo())
                        : null;
                WorkflowNode currentNode = resolveTaskNode(version, task);

                List<ReturnableNodeVO> engineNodes = workflowTemplate.getReturnableNodes(taskId);
                List<TaskHistory> histories = historyRepository.listByInstanceId(tenantIdStr, task.getInstanceId());
                nodePolicySupport.assertReturnTargetAllowed(
                        currentNode, request.getTargetNodeId(), engineNodes, histories);

                if (!CollectionUtils.isEmpty(request.getCcUserIds())) {
                    if (currentNode != null) {
                        nodePolicySupport.assertActionAllowed(currentNode, WorkflowActionType.CC);
                    }
                    assigneeResolver.assertActiveUsersInTenant(operator.effectiveTenantId(), request.getCcUserIds());
                }

                ProcessInstanceVO after = workflowTemplate.returnTask(ReturnTaskRequest.builder()
                        .taskId(taskId)
                        .targetNodeId(request.getTargetNodeId().trim())
                        .comment(WorkflowContextSupport.trimToNull(request.getComment()))
                        .ccUserIds(toUserIdStrings(request.getCcUserIds()))
                        .build());

                publishStatusChangedIfChanged(operator.effectiveTenantId(), after, previousStatus, operator.userId());
                Map<Long, RecipientUserDTO> userMap = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(),
                        StringUtils.hasText(after.getStarterId()) ? List.of(after.getStarterId()) : Collections.emptyList());
                Map<String, Object> maskedForm = formReadMasker.maskForTask(version, task.getNodeId(), after.getFormData());
                return viewAssembler.toInstanceVO(after, version != null ? version.getName() : null, maskedForm, userMap);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 将本人当前待办任务转办给同工作租户在职同事（拦截观察态、校验 {@code allowTransfer} 与目标用户在职状态）。
     *
     * @param operator 操作人与租户上下文
     * @param taskId   待办任务主键
     * @param request  转办目标用户与说明
     * @return 更新后的待办任务视图
     */
    @Transactional(rollbackFor = Exception.class)
    public io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO transferTask(
            WorkflowOperatorContext operator,
            Long taskId,
            WorkflowTransferTaskRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        if (taskId == null || request == null || request.getTargetUserId() == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "taskId 与 targetUserId 不能为空");
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                WorkflowTask task = requireOwnedTask(tenantIdStr, taskId, operator.userIdStr());
                ProcessInstance instance = instanceRepository.findById(tenantIdStr, task.getInstanceId());
                ProcessDefinitionVersion version = instance != null
                        ? versionRepository.findByProcessKeyAndVersion(
                                tenantIdStr, instance.getProcessKey(), instance.getVersionNo())
                        : null;
                WorkflowNode currentNode = resolveTaskNode(version, task);

                if (currentNode != null) {
                    nodePolicySupport.assertActionAllowed(currentNode, WorkflowActionType.TRANSFER);
                }
                assigneeResolver.assertActiveUsersInTenant(
                        operator.effectiveTenantId(), List.of(request.getTargetUserId()));
                if (!CollectionUtils.isEmpty(request.getCcUserIds())) {
                    if (currentNode != null) {
                        nodePolicySupport.assertActionAllowed(currentNode, WorkflowActionType.CC);
                    }
                    assigneeResolver.assertActiveUsersInTenant(operator.effectiveTenantId(), request.getCcUserIds());
                }

                WorkflowTaskVO transferred = workflowTemplate.transferTask(TransferTaskRequest.builder()
                        .taskId(taskId)
                        .targetUserId(String.valueOf(request.getTargetUserId()))
                        .comment(WorkflowContextSupport.trimToNull(request.getComment()))
                        .ccUserIds(toUserIdStrings(request.getCcUserIds()))
                        .build());

                ProcessInstanceVO instanceVo = workflowTemplate.getInstance(transferred.getInstanceId());
                Set<String> userIds = new LinkedHashSet<>();
                userIds.add(String.valueOf(request.getTargetUserId()));
                if (instanceVo != null && StringUtils.hasText(instanceVo.getStarterId())) {
                    userIds.add(instanceVo.getStarterId());
                }
                Map<Long, RecipientUserDTO> activeUsers = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), userIds);
                return viewAssembler.toTaskVO(transferred, instanceVo, activeUsers, false);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 对本人关联的流程实例发起人工抄送（拦截观察态、校验 IDOR 参与身份、节点 {@code allowCc} 与接收人在职有效）。
     *
     * @param operator   操作人与租户上下文
     * @param instanceId 流程实例主键
     * @param request    抄送接收人与附言参数
     */
    @Transactional(rollbackFor = Exception.class)
    public void ccProcess(
            WorkflowOperatorContext operator,
            Long instanceId,
            WorkflowCcProcessRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        if (instanceId == null || request == null || CollectionUtils.isEmpty(request.getReceiverIds())) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "instanceId 与接收人列表不能为空");
        }
        String tenantIdStr = operator.effectiveTenantIdStr();
        WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessInstance instance = instanceRepository.findById(tenantIdStr, instanceId);
                ProcessDefinitionVersion version = instance != null
                        ? versionRepository.findByProcessKeyAndVersion(
                                tenantIdStr, instance.getProcessKey(), instance.getVersionNo())
                        : null;
                accessGuard.assertCanAccessInstance(
                        tenantIdStr, instance, version, operator.userId(), operator.canMonitor());

                if (version != null && version.getGraph() != null) {
                    if (request.getTaskId() != null) {
                        WorkflowTask task = taskRepository.findById(tenantIdStr, request.getTaskId());
                        if (task == null || !Objects.equals(task.getInstanceId(), instanceId)) {
                            throw new BusinessException(
                                    ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "关联任务不存在或不属于当前流程实例");
                        }
                        WorkflowNode policyNode = WorkflowNodePolicySupport.findNodeById(
                                version.getGraph(), task.getNodeId());
                        if (policyNode != null) {
                            nodePolicySupport.assertActionAllowed(policyNode, WorkflowActionType.CC);
                        }
                    } else {
                        List<WorkflowTask> pendingTasks = taskRepository.listPendingByInstanceId(tenantIdStr, instanceId);
                        List<WorkflowTask> ownedPendingTasks = pendingTasks.stream()
                                .filter(t -> t != null && Objects.equals(operator.userIdStr(), t.getAssigneeId()))
                                .toList();
                        if (!ownedPendingTasks.isEmpty()) {
                            for (WorkflowTask ownedTask : ownedPendingTasks) {
                                WorkflowNode pendingNode = WorkflowNodePolicySupport.findNodeById(
                                        version.getGraph(), ownedTask.getNodeId());
                                if (pendingNode != null) {
                                    nodePolicySupport.assertActionAllowed(pendingNode, WorkflowActionType.CC);
                                }
                            }
                        } else {
                            WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
                            if (startNode != null) {
                                nodePolicySupport.assertActionAllowed(startNode, WorkflowActionType.CC);
                            }
                        }
                    }
                }
                assigneeResolver.assertActiveUsersInTenant(operator.effectiveTenantId(), request.getReceiverIds());

                workflowTemplate.ccProcess(CcProcessRequest.builder()
                        .instanceId(instanceId)
                        .taskId(request.getTaskId())
                        .targetUserIds(toUserIdStrings(request.getReceiverIds()))
                        .comment(WorkflowContextSupport.trimToNull(request.getComment()))
                        .build());
                return null;
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 分页查询当前用户收到的「抄送给我」收件箱记录。
     *
     * @param operator 操作人与租户上下文
     * @param query    分页筛选条件
     * @return 抄送记录分页结果
     */
    public PageResult<WorkflowCcRecordVO> pageCcRecords(WorkflowOperatorContext operator, WorkflowCcPageQuery query) {
        WorkflowCcPageQuery effective = query != null ? query : new WorkflowCcPageQuery();
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                CcRecordQuery engineQuery = new CcRecordQuery();
                engineQuery.setCurrent(effective.safeCurrent());
                engineQuery.setSize(effective.safeSize());
                engineQuery.setSorts(effective.getSorts());
                engineQuery.setInstanceId(effective.getInstanceId());
                engineQuery.setReadStatus(effective.getReadStatus());
                engineQuery.setReceiverId(operator.userIdStr());

                PageResult<CcRecordVO> page = workflowTemplate.pageCcRecords(engineQuery);
                List<CcRecordVO> records = page.getRecords();
                Map<Long, ProcessInstanceVO> instanceMap = loadInstancesBatch(tenantIdStr,
                        records.stream().map(CcRecordVO::getInstanceId).toList());
                Set<String> userIds = new LinkedHashSet<>();
                for (CcRecordVO cc : records) {
                    if (cc != null) {
                        if (StringUtils.hasText(cc.getReceiverId())) {
                            userIds.add(cc.getReceiverId());
                        }
                        if (StringUtils.hasText(cc.getSenderId())) {
                            userIds.add(cc.getSenderId());
                        }
                    }
                }
                Map<Long, RecipientUserDTO> activeUsers = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), userIds);

                return page.map(cc -> viewAssembler.toCcRecordVO(cc, instanceMap.get(cc.getInstanceId()), activeUsers));
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 标记单条本人收到的抄送记录为已读。
     *
     * @param operator 操作人与租户上下文
     * @param ccId     抄送记录主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void markCcRead(WorkflowOperatorContext operator, Long ccId) {
        operator.assertNotObservationForPersonalAction();
        if (ccId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "ccId 不能为空");
        }
        WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                workflowTemplate.markCcRead(ccId);
                return null;
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 批量标记当前用户抄送记录为已读。
     *
     * @param operator 操作人与租户上下文
     * @param ccIds    抄送记录主键列表
     * @return 实际标记已读条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int markCcReadBatch(WorkflowOperatorContext operator, List<Long> ccIds) {
        operator.assertNotObservationForPersonalAction();
        if (CollectionUtils.isEmpty(ccIds)) {
            return 0;
        }
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                return workflowTemplate.markCcReadBatch(ccIds);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    private PageResult<io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO> pageTasksInternal(
            WorkflowOperatorContext operator,
            WorkflowTaskPageQuery query,
            boolean todo
    ) {
        WorkflowTaskPageQuery effective = query != null ? query : new WorkflowTaskPageQuery();
        String tenantIdStr = operator.effectiveTenantIdStr();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                WorkflowTaskQuery engineQuery = new WorkflowTaskQuery();
                engineQuery.setCurrent(effective.safeCurrent());
                engineQuery.setSize(effective.safeSize());
                engineQuery.setSorts(effective.getSorts());
                engineQuery.setInstanceId(effective.getInstanceId());
                engineQuery.setNodeId(WorkflowContextSupport.trimToNull(effective.getNodeId()));
                engineQuery.setStatus(todo ? WorkflowTaskStatus.PENDING : effective.getStatus());
                engineQuery.setAssigneeId(operator.userIdStr());

                PageResult<WorkflowTaskVO> page = todo
                        ? workflowTemplate.pageTodoTasks(engineQuery)
                        : workflowTemplate.pageDoneTasks(engineQuery);

                List<WorkflowTaskVO> records = page.getRecords();
                Map<Long, ProcessInstanceVO> instanceMap = loadInstancesBatch(tenantIdStr,
                        records.stream().map(WorkflowTaskVO::getInstanceId).toList());
                Set<String> userIds = new LinkedHashSet<>();
                for (WorkflowTaskVO t : records) {
                    if (t != null && StringUtils.hasText(t.getAssigneeId())) {
                        userIds.add(t.getAssigneeId());
                    }
                    ProcessInstanceVO inst = t != null ? instanceMap.get(t.getInstanceId()) : null;
                    if (inst != null && StringUtils.hasText(inst.getStarterId())) {
                        userIds.add(inst.getStarterId());
                    }
                }
                Map<Long, RecipientUserDTO> activeUsers = viewAssembler.fetchActiveUsersMap(
                        operator.effectiveTenantId(), userIds);

                // 待办列表批量按去重 (processKey, versionNo) 一次加载定义版本并缓存节点必填预判结果（零 N+1）
                Map<String, ProcessDefinitionVersion> versionCache = new HashMap<>();
                Map<String, Boolean> quickApproveCache = new HashMap<>();
                boolean canQuickApproveInContext = todo && !operator.isCrossTenantObservation();
                if (canQuickApproveInContext && !CollectionUtils.isEmpty(records)) {
                    for (WorkflowTaskVO t : records) {
                        if (t == null || t.getStatus() != WorkflowTaskStatus.PENDING) {
                            continue;
                        }
                        ProcessInstanceVO inst = instanceMap.get(t.getInstanceId());
                        if (inst == null || !StringUtils.hasText(inst.getProcessKey()) || inst.getVersionNo() == null) {
                            continue;
                        }
                        String nodeCacheKey = inst.getProcessKey() + "@" + inst.getVersionNo() + "#" + t.getNodeId();
                        if (!quickApproveCache.containsKey(nodeCacheKey)) {
                            ProcessDefinitionVersion ver = getCachedVersion(
                                    tenantIdStr, inst.getProcessKey(), inst.getVersionNo(), versionCache);
                            quickApproveCache.put(nodeCacheKey, formReadMasker.isQuickApproveAllowed(ver, t.getNodeId()));
                        }
                    }
                }

                return page.map(t -> {
                    ProcessInstanceVO inst = instanceMap.get(t.getInstanceId());
                    boolean quickAllowed = false;
                    if (canQuickApproveInContext && t.getStatus() == WorkflowTaskStatus.PENDING && inst != null) {
                        String nodeCacheKey = inst.getProcessKey() + "@" + inst.getVersionNo() + "#" + t.getNodeId();
                        quickAllowed = Boolean.TRUE.equals(quickApproveCache.get(nodeCacheKey));
                    }
                    return viewAssembler.toTaskVO(t, inst, activeUsers, false, quickAllowed);
                });
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    private WorkflowTask requireOwnedTask(String tenantIdStr, Long taskId, String userIdStr) {
        WorkflowTask task = taskRepository.findById(tenantIdStr, taskId);
        if (task == null) {
            throw new WorkflowException(WorkflowResultCode.TASK_NOT_FOUND, "待办任务不存在: " + taskId);
        }
        if (!Objects.equals(userIdStr, task.getAssigneeId())) {
            throw new BusinessException(ExtWorkflowResultCode.TASK_OPERATOR_NOT_MATCH);
        }
        return task;
    }

    private ProcessDefinitionVersion resolveTargetVersion(String tenantIdStr, String processKey, Integer versionNo) {
        if (versionNo != null) {
            return versionRepository.findByProcessKeyAndVersion(tenantIdStr, processKey, versionNo);
        }
        ProcessDefinition def = definitionRepository.findByProcessKey(tenantIdStr, processKey);
        if (def != null && def.getPublishedVersion() != null) {
            return versionRepository.findByProcessKeyAndVersion(tenantIdStr, processKey, def.getPublishedVersion());
        }
        return versionRepository.findLatestByProcessKey(tenantIdStr, processKey);
    }

    private ProcessDefinitionVersion getCachedVersion(
            String tenantIdStr,
            String processKey,
            Integer versionNo,
            Map<String, ProcessDefinitionVersion> cache
    ) {
        if (!StringUtils.hasText(processKey) || versionNo == null) {
            return null;
        }
        String cacheKey = processKey + "@" + versionNo;
        if (cache.containsKey(cacheKey)) {
            return cache.get(cacheKey);
        }
        ProcessDefinitionVersion version = versionRepository.findByProcessKeyAndVersion(
                tenantIdStr, processKey, versionNo);
        cache.put(cacheKey, version);
        return version;
    }

    private Map<Long, ProcessInstanceVO> loadInstancesBatch(String tenantIdStr, List<Long> instanceIds) {
        if (CollectionUtils.isEmpty(instanceIds)) {
            return Collections.emptyMap();
        }
        Map<Long, ProcessInstanceVO> result = new HashMap<>();
        for (Long id : instanceIds) {
            if (id != null && !result.containsKey(id)) {
                ProcessInstanceVO inst = workflowTemplate.getInstance(id);
                if (inst != null) {
                    result.put(id, inst);
                }
            }
        }
        return result;
    }

    private static WorkflowNode resolveTaskNode(ProcessDefinitionVersion version, WorkflowTask task) {
        if (version == null || version.getGraph() == null || task == null) {
            return null;
        }
        return WorkflowNodePolicySupport.findNodeById(version.getGraph(), task.getNodeId());
    }

    private static Map<String, FieldPermission> filterOutHiddenPermissions(Map<String, FieldPermission> source) {
        if (CollectionUtils.isEmpty(source)) {
            return new LinkedHashMap<>();
        }
        Map<String, FieldPermission> filtered = new LinkedHashMap<>();
        for (Map.Entry<String, FieldPermission> entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && entry.getValue() != FieldPermission.HIDDEN) {
                filtered.put(entry.getKey(), entry.getValue());
            }
        }
        return filtered;
    }

    private static boolean canStarterWithdraw(ProcessDefinitionVersion version, List<WorkflowTask> tasks) {
        WithdrawPolicy policy = version != null && version.getPolicy() != null && version.getPolicy().getWithdrawPolicy() != null
                ? version.getPolicy().getWithdrawPolicy()
                : WithdrawPolicy.BEFORE_FIRST_APPROVAL;
        if (policy == WithdrawPolicy.DISABLED) {
            return false;
        }
        if (policy == WithdrawPolicy.ANYTIME_RUNNING) {
            return true;
        }
        if (CollectionUtils.isEmpty(tasks)) {
            return true;
        }
        for (WorkflowTask task : tasks) {
            if (task == null || task.getStatus() == null) {
                continue;
            }
            if (task.getStatus() == WorkflowTaskStatus.APPROVED
                    || task.getStatus() == WorkflowTaskStatus.REJECTED
                    || task.getStatus() == WorkflowTaskStatus.RETURNED) {
                return false;
            }
        }
        return true;
    }

    private void publishStatusChangedIfChanged(
            Long tenantId,
            ProcessInstanceVO vo,
            String previousStatus,
            Long operatorUserId
    ) {
        if (vo == null) {
            return;
        }
        String current = vo.getStatus() != null ? vo.getStatus().name() : null;
        if (!Objects.equals(previousStatus, current)) {
            publishStatusChanged(tenantId, vo, previousStatus, operatorUserId);
        }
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

    private static List<String> toUserIdStrings(List<Long> userIds) {
        if (CollectionUtils.isEmpty(userIds)) {
            return Collections.emptyList();
        }
        return userIds.stream().filter(Objects::nonNull).map(String::valueOf).distinct().toList();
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
