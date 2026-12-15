package io.github.atengk.solid.ext.taskcenter.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.AsyncTaskSubmitCommand;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskSubmitter;
import io.github.atengk.solid.ext.taskcenter.engine.AsyncTaskExecutionEngine;
import io.github.atengk.solid.ext.taskcenter.engine.TaskConcurrencyLock;
import io.github.atengk.solid.ext.taskcenter.engine.TaskHandlerRegistry;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 异步任务中心真实编程式提交门面实现（覆盖 {@code NoopSolidAsyncTaskSubmitter}），
 * 负责参数规范化、租户分布式锁原子并发配额判定、加密落库与事务提交后虚拟线程池派发。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class DefaultSolidAsyncTaskSubmitter implements SolidAsyncTaskSubmitter {

    private static final String TRACE_ID_KEY = "traceId";
    private static final int MAX_PARAMS_BYTES = 64 * 1024;
    private static final List<String> ACTIVE_STATUSES = List.of(
            AsyncTaskStatus.PENDING.name(),
            AsyncTaskStatus.RUNNING.name()
    );

    private final ExtAsyncTaskMapper taskMapper;
    private final TaskHandlerRegistry handlerRegistry;
    private final SolidExtTaskCenterProperties properties;
    private final TaskConcurrencyLock concurrencyLock;
    private final TransactionTemplate transactionTemplate;
    private final AsyncTaskExecutionEngine executionEngine;
    private final Clock clock;

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public Long submit(AsyncTaskSubmitCommand command) {
        return submitInternal(command, null);
    }

    /**
     * 内部重用提交管线并关联重跑来源任务主键。
     *
     * @param command         提交指令
     * @param rerunFromTaskId 来源任务主键（新建为 {@code null}，重跑非空）
     * @return 生成的新任务主键
     */
    public Long submitInternal(AsyncTaskSubmitCommand command, Long rerunFromTaskId) {
        if (command == null
                || command.tenantId() == null
                || command.operatorUserId() == null
                || !StringUtils.hasText(command.operatorUsername())) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "任务提交操作人与租户上下文不能为空");
        }
        SolidAsyncTaskHandler handler = handlerRegistry.getRequired(command.taskCode());

        // 1. 提交期校验并规范化业务参数，同时生成仅含脱敏可读字段的展示摘要
        String normalizedParamsJson = normalizeAndGuardParams(handler, command.paramsJson());
        String displayParamsJson = safeFormatDisplayParams(handler, command.tenantId(), normalizedParamsJson);
        String resolvedTaskName = resolveTaskName(command.taskName(), handler);
        boolean hasSource = StringUtils.hasText(command.sourceObjectKey());
        if (handler.isSourceFileRequired() && !hasSource) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "当前导入任务必须关联已上传源文件");
        }

        // 2. 在租户级分布式互斥锁保护下串行检查个人与租户活跃配额并落库 PENDING 台账
        Long taskId = concurrencyLock.executeWithTenantLock(command.tenantId(), () ->
                TenantContextHolder.runWithTenant(command.tenantId(), () ->
                        transactionTemplate.execute(status -> persistPendingTaskInTx(
                                command,
                                handler,
                                rerunFromTaskId,
                                resolvedTaskName,
                                normalizedParamsJson,
                                displayParamsJson,
                                hasSource
                        ))
                )
        );
        if (taskId == null) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "创建异步任务失败");
        }

        // 3. 事务提交后再派发受管虚拟线程池，避免工作线程早于物理提交查无此行
        dispatchAfterCommit(taskId);
        return taskId;
    }

    private Long persistPendingTaskInTx(
            AsyncTaskSubmitCommand command,
            SolidAsyncTaskHandler handler,
            Long rerunFromTaskId,
            String resolvedTaskName,
            String normalizedParamsJson,
            String displayParamsJson,
            boolean hasSource
    ) {
        Long tenantId = command.tenantId();
        Long userId = command.operatorUserId();

        long userActiveCount = safeCount(taskMapper.selectCount(
                Wrappers.<ExtAsyncTask>lambdaQuery()
                        .eq(ExtAsyncTask::getTenantId, tenantId)
                        .eq(ExtAsyncTask::getOperatorUserId, userId)
                        .in(ExtAsyncTask::getStatus, ACTIVE_STATUSES)
        ));
        if (userActiveCount >= properties.getMaxConcurrentPerUser()) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_USER_CONCURRENCY_EXCEEDED,
                    "个人当前活跃异步任务已达上限 (" + properties.getMaxConcurrentPerUser() + ")，请等待部分完成后再试"
            );
        }

        long tenantActiveCount = safeCount(taskMapper.selectCount(
                Wrappers.<ExtAsyncTask>lambdaQuery()
                        .eq(ExtAsyncTask::getTenantId, tenantId)
                        .in(ExtAsyncTask::getStatus, ACTIVE_STATUSES)
        ));
        if (tenantActiveCount >= properties.getMaxConcurrentPerTenant()) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_TENANT_CONCURRENCY_EXCEEDED,
                    "当前租户全局活跃异步任务已达上限 (" + properties.getMaxConcurrentPerTenant() + ")，请稍后提交"
            );
        }

        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        ExtAsyncTask entity = new ExtAsyncTask();
        entity.setTenantId(tenantId);
        entity.setTaskCode(handler.getTaskCode());
        entity.setTaskName(resolvedTaskName);
        entity.setTaskType(handler.getTaskType().name());
        entity.setCommitMode(handler.getCommitMode().name());
        entity.setRerunFromTaskId(rerunFromTaskId);
        entity.setStatus(AsyncTaskStatus.PENDING.name());
        entity.setProgress(0);
        entity.setStageMessage("排队等待执行");
        entity.setTotalCount(0L);
        entity.setProcessedCount(0L);
        entity.setSuccessCount(0L);
        entity.setFailCount(0L);
        entity.setOperatorUserId(userId);
        entity.setOperatorUsername(command.operatorUsername().trim());
        entity.setOperatorOwnerTenantId(command.operatorOwnerTenantId() != null ? command.operatorOwnerTenantId() : tenantId);
        entity.setOperatorSuperAdmin(command.operatorSuperAdmin() ? 1 : 0);
        entity.setParamsJson(normalizedParamsJson);
        entity.setParamsDisplayJson(displayParamsJson);
        entity.setSourceObjectKey(hasSource ? command.sourceObjectKey() : null);
        entity.setSourceFilename(hasSource ? command.sourceFilename() : null);
        entity.setSourceFileSize(hasSource ? Math.max(0L, command.sourceFileSize()) : 0L);
        entity.setSourceCleaned(hasSource ? 0 : 1);
        entity.setArtifactFileSize(0L);
        entity.setArtifactCleaned(0);
        entity.setTraceId(TaskContextSupport.trimToNull(MDC.get(TRACE_ID_KEY)));
        entity.setCreateBy(command.operatorUsername().trim());
        entity.setCreateTime(now);
        entity.setUpdateTime(now);

        taskMapper.insert(entity);
        return entity.getId();
    }

    private void dispatchAfterCommit(Long taskId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executionEngine.dispatch(taskId);
                }
            });
            return;
        }
        executionEngine.dispatch(taskId);
    }

    private static String normalizeAndGuardParams(SolidAsyncTaskHandler handler, String rawParamsJson) {
        String normalized = handler.normalizeAndValidateParams(rawParamsJson);
        String resolved = StringUtils.hasText(normalized) ? normalized : "{}";
        if (resolved.getBytes(StandardCharsets.UTF_8).length > MAX_PARAMS_BYTES) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "任务业务参数体积超过 64KB 上限");
        }
        return resolved;
    }

    private static String safeFormatDisplayParams(
            SolidAsyncTaskHandler handler,
            Long tenantId,
            String normalizedParamsJson
    ) {
        String formatted = handler.formatDisplayParams(tenantId, normalizedParamsJson);
        return StringUtils.hasText(formatted) ? formatted : "{}";
    }

    private static String resolveTaskName(String customTaskName, SolidAsyncTaskHandler handler) {
        String trimmed = TaskContextSupport.trimToNull(customTaskName);
        if (trimmed == null) {
            return handler.getDisplayName();
        }
        return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
    }

    private static long safeCount(Long count) {
        return count != null ? count : 0L;
    }
}
