package io.github.atengk.solid.ext.workflow.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.workflow.exception.WorkflowException;
import io.github.atengk.boot.workflow.exception.WorkflowResultCode;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.boot.workflow.spi.repository.WorkflowTaskRepository;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.request.WorkflowApproveTaskRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowBatchApproveRequest;
import io.github.atengk.solid.ext.workflow.security.WorkflowFormReadMasker;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowBatchApproveItemVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowBatchApproveResultVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 审批待办快捷批量同意编排服务（逐条独立事务 {@code PROPAGATION_REQUIRES_NEW}，绝不因单条失败回滚同批合法任务）。
 * <p>
 * 编排流程：
 * 1. 前置校验非跨租户观察态、任务主键列表合法性与去重上限（最多 20 条，超限抛 {@code 120027}）；
 * 2. 逐条开启独立新事务校验任务归属当前操作人及当前节点不存在生效 {@code REQUIRED} 字段
 *    （父级子表为 {@code READONLY}/{@code HIDDEN} 时忽略子列 {@code REQUIRED}，存在生效必填字段返 {@code 120026}）；
 * 3. 通过校验后委托 {@link WorkflowRuntimeService#approveTask} 推进流程，捕获单条异常记入明细继续处理下一条。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
public class WorkflowBatchApproveService {

    /**
     * 单次快捷批量同意允许的最大去重任务数
     */
    public static final int MAX_BATCH_SIZE = 20;

    private static final int MAX_COMMENT_LENGTH = 500;

    private final WorkflowRuntimeService runtimeService;
    private final WorkflowTaskRepository taskRepository;
    private final ProcessInstanceRepository instanceRepository;
    private final ProcessDefinitionVersionRepository versionRepository;
    private final WorkflowFormReadMasker formReadMasker;
    private final ObjectProvider<PlatformTransactionManager> transactionManagerProvider;

    /**
     * 构造快捷批量同意编排服务。
     *
     * @param runtimeService             工作流运行时办理服务
     * @param taskRepository             任务仓储
     * @param instanceRepository         实例仓储
     * @param versionRepository          定义版本仓储
     * @param formReadMasker             节点字段权限与必填预判仲裁器
     * @param transactionManagerProvider 事务管理器提供器（为每条任务构建 {@code REQUIRES_NEW} 独立事务）
     */
    public WorkflowBatchApproveService(
            WorkflowRuntimeService runtimeService,
            WorkflowTaskRepository taskRepository,
            ProcessInstanceRepository instanceRepository,
            ProcessDefinitionVersionRepository versionRepository,
            WorkflowFormReadMasker formReadMasker,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider
    ) {
        this.runtimeService = runtimeService;
        this.taskRepository = taskRepository;
        this.instanceRepository = instanceRepository;
        this.versionRepository = versionRepository;
        this.formReadMasker = formReadMasker;
        this.transactionManagerProvider = transactionManagerProvider;
    }

    /**
     * 执行无必填表单待办的快捷批量同意（外层不开启事务，逐条在独立新事务内提交或回滚）。
     *
     * @param operator 当前操作人与租户上下文
     * @param request  批量同意请求参数
     * @return 聚合汇总与逐条执行明细视图
     */
    public WorkflowBatchApproveResultVO batchApprove(
            WorkflowOperatorContext operator,
            WorkflowBatchApproveRequest request
    ) {
        // 1. 强拦截跨租户观察态并清洗去重入参
        operator.assertNotObservationForPersonalAction();
        if (request == null || CollectionUtils.isEmpty(request.getTaskIds())) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "待批量同意的任务主键列表不能为空");
        }
        Set<Long> uniqueTaskIds = new LinkedHashSet<>(request.getTaskIds().size());
        for (Long taskId : request.getTaskIds()) {
            if (taskId == null || taskId <= 0L) {
                throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "待办任务主键必须为正整数");
            }
            uniqueTaskIds.add(taskId);
        }
        if (uniqueTaskIds.size() > MAX_BATCH_SIZE) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_BATCH_APPROVE_LIMIT_EXCEEDED);
        }
        String comment = WorkflowContextSupport.trimToNull(request.getComment());
        if (comment != null && comment.length() > MAX_COMMENT_LENGTH) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "审批意见不能超过 500 个字符");
        }

        TransactionTemplate requiresNewTemplate = buildRequiresNewTransactionTemplate();

        // 2. 逐条独立事务执行，单条异常隔离不回滚同批其他合法任务
        List<WorkflowBatchApproveItemVO> items = new ArrayList<>(uniqueTaskIds.size());
        int successCount = 0;
        int failCount = 0;
        for (Long taskId : uniqueTaskIds) {
            WorkflowBatchApproveItemVO item = executeSingleSafely(operator, taskId, comment, requiresNewTemplate);
            items.add(item);
            if (item.isSuccess()) {
                successCount++;
            } else {
                failCount++;
            }
        }

        return WorkflowBatchApproveResultVO.builder()
                .totalCount(uniqueTaskIds.size())
                .successCount(successCount)
                .failCount(failCount)
                .items(items)
                .build();
    }

    private WorkflowBatchApproveItemVO executeSingleSafely(
            WorkflowOperatorContext operator,
            Long taskId,
            String comment,
            TransactionTemplate requiresNewTemplate
    ) {
        final Long[] resolvedInstanceId = new Long[1];
        try {
            WorkflowInstanceVO updated = runInRequiresNew(requiresNewTemplate, () -> {
                String tenantIdStr = operator.effectiveTenantIdStr();
                return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
                    WorkflowTask task = taskRepository.findById(tenantIdStr, taskId);
                    if (task == null) {
                        throw new WorkflowException(WorkflowResultCode.TASK_NOT_FOUND, "待办任务不存在: " + taskId);
                    }
                    resolvedInstanceId[0] = task.getInstanceId();
                    if (!Objects.equals(operator.userIdStr(), task.getAssigneeId())) {
                        throw new BusinessException(ExtWorkflowResultCode.TASK_OPERATOR_NOT_MATCH);
                    }
                    ProcessInstance instance = instanceRepository.findById(tenantIdStr, task.getInstanceId());
                    ProcessDefinitionVersion version = instance != null
                            ? versionRepository.findByProcessKeyAndVersion(
                                    tenantIdStr, instance.getProcessKey(), instance.getVersionNo())
                            : null;
                    if (formReadMasker.hasEffectiveRequiredFields(version, task.getNodeId())) {
                        throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_BATCH_APPROVE_REQUIRED_FIELDS);
                    }

                    WorkflowApproveTaskRequest approveRequest = new WorkflowApproveTaskRequest();
                    approveRequest.setComment(comment);
                    return runtimeService.approveTask(operator, taskId, approveRequest);
                });
            });
            return WorkflowBatchApproveItemVO.builder()
                    .taskId(taskId)
                    .instanceId(updated != null ? updated.getId() : resolvedInstanceId[0])
                    .success(true)
                    .code(CommonResultCode.SUCCESS.getCode())
                    .message("审批通过")
                    .instanceStatus(updated != null && updated.getStatus() != null ? updated.getStatus().name() : null)
                    .build();
        } catch (RuntimeException ex) {
            RuntimeException unwrapped = WorkflowContextSupport.unwrapExtBusinessException(ex);
            if (unwrapped instanceof BusinessException be) {
                return WorkflowBatchApproveItemVO.builder()
                        .taskId(taskId)
                        .instanceId(resolvedInstanceId[0])
                        .success(false)
                        .code(be.getCode())
                        .message(be.getMessage())
                        .build();
            }
            if (unwrapped instanceof WorkflowException we) {
                return WorkflowBatchApproveItemVO.builder()
                        .taskId(taskId)
                        .instanceId(resolvedInstanceId[0])
                        .success(false)
                        .code(we.getCode())
                        .message(we.getMessage())
                        .build();
            }
            log.warn("快捷批量同意单条执行异常（已隔离不回滚同批其他任务）: taskId={}, tenantId={}, err={}",
                    taskId, operator.effectiveTenantId(), unwrapped.getMessage(), unwrapped);
            return WorkflowBatchApproveItemVO.builder()
                    .taskId(taskId)
                    .instanceId(resolvedInstanceId[0])
                    .success(false)
                    .code(CommonResultCode.INTERNAL_SERVER_ERROR.getCode())
                    .message("该任务审批处理失败，请打开详情重试")
                    .build();
        }
    }

    private TransactionTemplate buildRequiresNewTransactionTemplate() {
        PlatformTransactionManager txManager = transactionManagerProvider != null
                ? transactionManagerProvider.getIfAvailable()
                : null;
        if (txManager == null) {
            return null;
        }
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private static <T> T runInRequiresNew(TransactionTemplate template, Supplier<T> action) {
        if (template == null) {
            return action.get();
        }
        return template.execute(status -> action.get());
    }
}
