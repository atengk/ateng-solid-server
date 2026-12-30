package io.github.atengk.solid.ext.taskcenter.engine;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.excel.exception.ExcelCancelledException;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskFinishedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 异步任务中心核心受管执行引擎：负责虚拟线程池有界调度、开跑前零密文安全复核、
 * 线程上下文与 {@code B65} 超管权限透传重建、5 分钟分布式租约 60 秒心跳续租、
 * 跨实例取消穿透、优雅停机 15 秒等待及终态领域事件发布。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
public class AsyncTaskExecutionEngine implements SmartLifecycle {

    private static final String TRACE_ID_KEY = "traceId";
    private static final String SHUTDOWN_ERROR_MESSAGE = "服务实例重启中断";
    private static final String SECURITY_REJECTED_MESSAGE = "异步开跑安全复核未通过（租户停用、提交人停用或权限已变更）";

    private final ExtAsyncTaskMapper taskMapper;
    private final TaskHandlerRegistry handlerRegistry;
    private final SolidExtTaskCenterProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<RemotePermissionService> remotePermissionServiceProvider;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<DomainEventPublisher> domainEventPublisherProvider;
    private final TaskProgressStore progressStore;
    private final TaskCancelCoordinator cancelCoordinator;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final String workerNodeId;
    private final Semaphore nodeConcurrencySemaphore;
    private final ExecutorService virtualTaskExecutor;
    private final ScheduledExecutorService leaseHeartbeatExecutor;
    private final ConcurrentHashMap<Long, InFlightExecution> inFlightExecutions = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    /**
     * 构造异步任务受管执行引擎。
     *
     * @param taskMapper                      任务台账持久层映射
     * @param handlerRegistry                 处理器白名单注册表
     * @param properties                      任务中心强类型配置
     * @param tenantPropertiesProvider        多租户配置提供器
     * @param remoteTenantServiceProvider     租户可用性契约提供器
     * @param remotePermissionServiceProvider 零密文权限复核契约提供器
     * @param storageOperationsProvider       对象存储门面提供器
     * @param domainEventPublisherProvider    领域事件发布器提供器
     * @param progressStore                   热进度缓存
     * @param cancelCoordinator               跨实例取消协同器
     * @param objectMapper                    JSON 序列化器
     * @param clock                           系统时钟
     */
    public AsyncTaskExecutionEngine(
            ExtAsyncTaskMapper taskMapper,
            TaskHandlerRegistry handlerRegistry,
            SolidExtTaskCenterProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
            ObjectProvider<RemotePermissionService> remotePermissionServiceProvider,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<DomainEventPublisher> domainEventPublisherProvider,
            TaskProgressStore progressStore,
            TaskCancelCoordinator cancelCoordinator,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.taskMapper = taskMapper;
        this.handlerRegistry = handlerRegistry;
        this.properties = properties;
        this.tenantPropertiesProvider = tenantPropertiesProvider;
        this.remoteTenantServiceProvider = remoteTenantServiceProvider;
        this.remotePermissionServiceProvider = remotePermissionServiceProvider;
        this.storageOperationsProvider = storageOperationsProvider;
        this.domainEventPublisherProvider = domainEventPublisherProvider;
        this.progressStore = progressStore;
        this.cancelCoordinator = cancelCoordinator;
        this.objectMapper = objectMapper;
        this.clock = clock;

        this.workerNodeId = resolveWorkerNodeId();
        this.nodeConcurrencySemaphore = new Semaphore(Math.max(1, properties.getMaxNodeConcurrency()));
        this.virtualTaskExecutor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("solid-async-task-", 0).factory()
        );
        this.leaseHeartbeatExecutor = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon(true).name("solid-async-task-lease").factory()
        );
    }

    /**
     * 获取当前服务节点执行标识（用于 {@code ext_async_task.worker_node} 租约归属记录）。
     *
     * @return 节点标识
     */
    public String getWorkerNodeId() {
        return workerNodeId;
    }

    /**
     * 向本机虚拟线程执行池异步派发指定主键任务（优雅停机期直接拒绝新派发）。
     *
     * @param taskId 任务主键
     */
    public void dispatch(Long taskId) {
        if (taskId == null) {
            return;
        }
        if (shuttingDown.get() || !running.get()) {
            log.warn("任务中心引擎已停止或正在优雅停机，拒绝新任务派发（保留 PENDING 等待其他节点或自愈）: taskId={}", taskId);
            return;
        }
        AtomicReference<Future<?>> taskFutureRef = new AtomicReference<>();
        CountDownLatch futureReadyLatch = new CountDownLatch(1);
        Future<?> submittedFuture = virtualTaskExecutor.submit(() -> {
            awaitFuturePublished(futureReadyLatch);
            executeTaskSafely(taskId, taskFutureRef.get());
        });
        taskFutureRef.set(submittedFuture);
        futureReadyLatch.countDown();
    }

    private static void awaitFuturePublished(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void start() {
        shuttingDown.set(false);
        running.set(true);
    }

    @Override
    public void stop() {
        stop(null);
    }

    @Override
    public void stop(Runnable callback) {
        shuttingDown.set(true);
        running.set(false);
        try {
            awaitGracefulDrainAndConvergeStragglers();
            virtualTaskExecutor.shutdown();
            leaseHeartbeatExecutor.shutdownNow();
        } finally {
            if (callback != null) {
                callback.run();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        // 高 Phase 先于数据库连接池与 Redis 容器执行优雅停机，确保停机收敛刷库通道存活
        return Integer.MAX_VALUE - 100;
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    /**
     * 将终态任务领域事件交由 {@link DomainEventPublisher} 发布，容错缺失发布器场景。
     *
     * @param event 已进入不可逆终态的任务事件
     */
    public void publishFinishedEventSafely(AsyncTaskFinishedEvent event) {
        if (event == null) {
            return;
        }
        DomainEventPublisher publisher = domainEventPublisherProvider != null
                ? domainEventPublisherProvider.getIfAvailable()
                : null;
        if (publisher == null) {
            return;
        }
        try {
            publisher.publish(event);
        } catch (Exception ex) {
            log.warn("发布 AsyncTaskFinishedEvent 失败: taskId={}, error={}", event.getTaskId(), ex.getMessage(), ex);
        }
    }

    /**
     * 物理删除任务导入源文件，成功删除或原本无源文件时返回 {@code true}。
     *
     * @param sourceObjectKey 导入源文件对象键
     * @return 是否已物理清理完毕
     */
    public boolean deleteSourceObjectQuietly(String sourceObjectKey) {
        if (!StringUtils.hasText(sourceObjectKey)) {
            return true;
        }
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            return false;
        }
        try {
            return storage.delete(sourceObjectKey);
        } catch (Exception ex) {
            log.warn("终态即时清理导入源文件异常（将由低峰补扫兜底）: sourceObjectKey={}", sourceObjectKey, ex);
            return false;
        }
    }

    private void executeTaskSafely(Long taskId, Future<?> runningFuture) {
        boolean semaphoreAcquired = false;
        try {
            nodeConcurrencySemaphore.acquire();
            semaphoreAcquired = true;
            if (shuttingDown.get()) {
                return;
            }

            // 1. 脱离租户拦截加载待执行任务（StrictEncryptTypeHandler 自动解密 paramsJson）
            ExtAsyncTask task = TenantContextHolder.runWithoutTenant(() -> taskMapper.selectById(taskId));
            if (task == null || !AsyncTaskStatus.PENDING.name().equals(task.getStatus())) {
                return;
            }

            // 2. 入跑前二次检测跨实例取消标记，命中即原地收敛 CANCELLED 并清源文件
            if (cancelCoordinator.isCancelledImmediate(taskId, null)) {
                concludePendingAsCancelled(task);
                return;
            }

            // 3. 校验处理器仍注册可用并执行开跑前零密文实时安全复核
            SolidAsyncTaskHandler handler = handlerRegistry.find(task.getTaskCode()).orElse(null);
            if (handler == null) {
                concludePendingAsFailed(
                        task,
                        String.valueOf(ExtTaskCenterResultCode.TASK_CODE_UNSUPPORTED.getCode()),
                        "异步任务处理器未注册: " + task.getTaskCode()
                );
                return;
            }
            ActorExecutionCheckDTO securityCheck = verifySecurityBeforeExecution(task, handler);
            if (securityCheck == null || !securityCheck.userActive() || !securityCheck.permitted()) {
                concludePendingAsFailed(
                        task,
                        String.valueOf(ExtTaskCenterResultCode.TASK_EXECUTION_SECURITY_REJECTED.getCode()),
                        SECURITY_REJECTED_MESSAGE
                );
                return;
            }

            // 4. CAS 抢占 RUNNING 状态并写入节点标识与 5 分钟初始租约
            LocalDateTime startTime = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
            LocalDateTime initialLease = startTime.plus(properties.getLeaseDuration());
            int claimed = TenantContextHolder.runWithoutTenant(() -> taskMapper.update(
                    null,
                    Wrappers.<ExtAsyncTask>lambdaUpdate()
                            .eq(ExtAsyncTask::getId, taskId)
                            .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.PENDING.name())
                            .set(ExtAsyncTask::getStatus, AsyncTaskStatus.RUNNING.name())
                            .set(ExtAsyncTask::getWorkerNode, workerNodeId)
                            .set(ExtAsyncTask::getLeaseExpireTime, initialLease)
                            .set(ExtAsyncTask::getStartedAt, startTime)
                            .set(ExtAsyncTask::getStageMessage, "正在执行任务")
                            .set(ExtAsyncTask::getUpdateTime, startTime)
            ));
            if (claimed <= 0) {
                return;
            }

            runClaimedTask(task, handler, securityCheck, runningFuture);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.debug("任务等待并发信号量期间被中断: taskId={}", taskId);
        } catch (Throwable ex) {
            log.error("异步任务引擎外层调度意外异常: taskId={}", taskId, ex);
        } finally {
            if (semaphoreAcquired) {
                nodeConcurrencySemaphore.release();
            }
        }
    }

    private void runClaimedTask(
            ExtAsyncTask task,
            SolidAsyncTaskHandler handler,
            ActorExecutionCheckDTO securityCheck,
            Future<?> runningFuture
    ) {
        Long taskId = task.getId();
        ManagedAsyncTaskContext context = new ManagedAsyncTaskContext(
                task,
                handler,
                task.getParamsJson(),
                securityCheck.superAdmin(),
                taskMapper,
                properties,
                progressStore,
                cancelCoordinator,
                storageOperationsProvider,
                objectMapper,
                clock
        );

        CountDownLatch completionLatch = new CountDownLatch(1);
        AtomicBoolean shutdownForcedFailed = new AtomicBoolean(false);
        Thread workerThread = Thread.currentThread();
        inFlightExecutions.put(taskId, new InFlightExecution(
                task, context, workerThread, completionLatch, shutdownForcedFailed
        ));
        cancelCoordinator.registerRunning(taskId, runningFuture, context.getLocalCancelFlag());

        long heartbeatPeriodMs = Math.max(1000L, properties.getHeartbeatInterval().toMillis());
        ScheduledFuture<?> heartbeatFuture = leaseHeartbeatExecutor.scheduleAtFixedRate(
                () -> renewLeaseQuietly(taskId),
                heartbeatPeriodMs,
                heartbeatPeriodMs,
                TimeUnit.MILLISECONDS
        );

        Throwable executionError = null;
        try {
            // 重建业务工作线程上下文；SuperAdmin 状态以开跑实时复核结果为准，并依赖 B65 透传至子池
            TenantContextHolder.setTenantId(task.getTenantId());
            UserContextHolder.setUserId(task.getOperatorUserId());
            DataPermissionContextHolder.clear();
            if (securityCheck.superAdmin()) {
                DataPermissionContextHolder.setSuperAdmin(true);
            }
            if (StringUtils.hasText(task.getTraceId())) {
                MDC.put(TRACE_ID_KEY, task.getTraceId());
            }

            handler.execute(context);
        } catch (Throwable ex) {
            executionError = ex;
        } finally {
            heartbeatFuture.cancel(false);
            cancelCoordinator.unregisterRunning(taskId);
            DataPermissionContextHolder.clear();
            UserContextHolder.clear();
            TenantContextHolder.clear();
            MDC.clear();

            // 清理中断标志，防止后续终态落库、源文件物理清理与事件发布因 InterruptedException 失败
            boolean interruptedOnExit = Thread.interrupted();
            try {
                if (!shutdownForcedFailed.get()) {
                    finalizeRunningExecution(
                            task, handler, context, executionError, interruptedOnExit);
                }
            } finally {
                inFlightExecutions.remove(taskId);
                completionLatch.countDown();
            }
        }
    }

    private void finalizeRunningExecution(
            ExtAsyncTask task,
            SolidAsyncTaskHandler handler,
            ManagedAsyncTaskContext context,
            Throwable executionError,
            boolean interruptedOnExit
    ) {
        Long taskId = task.getId();
        boolean cancelled = isCancellationThrowable(executionError)
                || cancelCoordinator.isCancelledImmediate(taskId, context.getLocalCancelFlag())
                || (interruptedOnExit && !shuttingDown.get());

        boolean interruptedByShutdown = !cancelled && shuttingDown.get() && (executionError != null || interruptedOnExit);

        AsyncTaskStatus targetStatus;
        String errorCode = null;
        String errorMessage = null;
        int finalProgress = context.getRecordedProgress();
        String finalStage;

        if (cancelled) {
            targetStatus = AsyncTaskStatus.CANCELLED;
            errorMessage = "任务已取消";
            finalStage = "任务已取消";
        } else if (interruptedByShutdown) {
            targetStatus = AsyncTaskStatus.FAILED;
            errorMessage = SHUTDOWN_ERROR_MESSAGE;
            finalStage = SHUTDOWN_ERROR_MESSAGE;
        } else if (executionError != null) {
            targetStatus = AsyncTaskStatus.FAILED;
            errorCode = extractErrorCode(executionError);
            errorMessage = TaskContextSupport.truncateSingleLine(
                    StringUtils.hasText(executionError.getMessage()) ? executionError.getMessage() : "异步任务执行失败",
                    500
            );
            finalStage = "执行失败";
        } else {
            long success = context.getRecordedSuccessCount();
            long fail = context.getRecordedFailCount();
            if (handler.getCommitMode() == AsyncTaskCommitMode.PARTIAL_COMMIT && success == 0L && fail > 0L) {
                targetStatus = AsyncTaskStatus.FAILED;
                errorCode = String.valueOf(ExtTaskCenterResultCode.TASK_PARAMS_INVALID.getCode());
                errorMessage = "部分提交导入任务无成功记录";
                finalProgress = 100;
                finalStage = "全部失败";
            } else if (handler.getCommitMode() == AsyncTaskCommitMode.PARTIAL_COMMIT && success > 0L && fail > 0L) {
                targetStatus = AsyncTaskStatus.PARTIAL_SUCCESS;
                finalProgress = 100;
                finalStage = "部分成功";
            } else {
                targetStatus = AsyncTaskStatus.SUCCESS;
                finalProgress = 100;
                finalStage = "执行完成";
            }
        }

        // 若是导出/非导入任务取消且此前竞态产出了产物对象，则物理销毁不留半成品
        boolean allowCancelledImportArtifact = handler.getTaskType() == AsyncTaskType.IMPORT
                && handler.getCommitMode() == AsyncTaskCommitMode.PARTIAL_COMMIT;
        String artifactKey = context.getArtifactObjectKey();
        String artifactFilename = context.getArtifactFilename();
        String artifactContentType = context.getArtifactContentType();
        long artifactFileSize = context.getArtifactFileSize();
        LocalDateTime artifactExpireTime = context.getArtifactExpireTime();

        if ((targetStatus == AsyncTaskStatus.CANCELLED || targetStatus == AsyncTaskStatus.FAILED)
                && !allowCancelledImportArtifact
                && StringUtils.hasText(artifactKey)) {
            deleteArtifactQuietly(artifactKey);
            artifactKey = null;
            artifactFilename = null;
            artifactContentType = null;
            artifactFileSize = 0L;
            artifactExpireTime = null;
        }

        boolean sourceCleaned = deleteSourceObjectQuietly(task.getSourceObjectKey());
        progressStore.evict(taskId);
        String summaryJson = context.serializeResultSummaryJson();
        LocalDateTime finishedAt = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));

        LambdaUpdateWrapper<ExtAsyncTask> casUpdate = Wrappers.<ExtAsyncTask>lambdaUpdate()
                .eq(ExtAsyncTask::getId, taskId)
                .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.RUNNING.name())
                .set(ExtAsyncTask::getStatus, targetStatus.name())
                .set(ExtAsyncTask::getProgress, finalProgress)
                .set(ExtAsyncTask::getStageMessage, finalStage)
                .set(ExtAsyncTask::getTotalCount, context.getRecordedTotalCount())
                .set(ExtAsyncTask::getProcessedCount, context.getRecordedProcessedCount())
                .set(ExtAsyncTask::getSuccessCount, context.getRecordedSuccessCount())
                .set(ExtAsyncTask::getFailCount, context.getRecordedFailCount())
                .set(ExtAsyncTask::getErrorCode, errorCode)
                .set(ExtAsyncTask::getErrorMessage, errorMessage)
                .set(ExtAsyncTask::getResultSummaryJson, summaryJson)
                .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : 0)
                .set(ExtAsyncTask::getArtifactObjectKey, artifactKey)
                .set(ExtAsyncTask::getArtifactFilename, artifactFilename)
                .set(ExtAsyncTask::getArtifactContentType, artifactContentType)
                .set(ExtAsyncTask::getArtifactFileSize, artifactFileSize)
                .set(ExtAsyncTask::getArtifactExpireTime, artifactExpireTime)
                .set(ExtAsyncTask::getArtifactCleaned, 0)
                .set(ExtAsyncTask::getLeaseExpireTime, null)
                .set(ExtAsyncTask::getFinishedAt, finishedAt)
                .set(ExtAsyncTask::getUpdateTime, finishedAt);

        int updated = TenantContextHolder.runWithoutTenant(() -> taskMapper.update(null, casUpdate));
        if (updated > 0) {
            publishFinishedEventSafely(AsyncTaskFinishedEvent.builder()
                    .tenantId(task.getTenantId())
                    .operatorOwnerTenantId(task.getOperatorOwnerTenantId())
                    .traceId(task.getTraceId())
                    .taskId(taskId)
                    .operatorUserId(task.getOperatorUserId())
                    .taskCode(task.getTaskCode())
                    .taskName(task.getTaskName())
                    .taskType(AsyncTaskType.valueOf(task.getTaskType()))
                    .finalStatus(targetStatus)
                    .totalCount(context.getRecordedTotalCount())
                    .successCount(context.getRecordedSuccessCount())
                    .failCount(context.getRecordedFailCount())
                    .hasArtifact(StringUtils.hasText(artifactKey))
                    .errorMessage(errorMessage)
                    .finishedAt(finishedAt)
                    .build());
            return;
        }

        // 若已被并发 API/删人事件抢先置为 CANCELLED，仅补齐真实计数、结果摘要与导入纠错产物而不覆写 CANCELLED 结论
        ExtAsyncTask latest = TenantContextHolder.runWithoutTenant(() -> taskMapper.selectById(taskId));
        if (latest != null && AsyncTaskStatus.CANCELLED.name().equals(latest.getStatus())) {
            String sealedArtifactKey = allowCancelledImportArtifact ? artifactKey : null;
            if (!allowCancelledImportArtifact && StringUtils.hasText(artifactKey)) {
                deleteArtifactQuietly(artifactKey);
            }
            LambdaUpdateWrapper<ExtAsyncTask> sealCancelCounts = Wrappers.<ExtAsyncTask>lambdaUpdate()
                    .eq(ExtAsyncTask::getId, taskId)
                    .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.CANCELLED.name())
                    .set(ExtAsyncTask::getTotalCount, context.getRecordedTotalCount())
                    .set(ExtAsyncTask::getProcessedCount, context.getRecordedProcessedCount())
                    .set(ExtAsyncTask::getSuccessCount, context.getRecordedSuccessCount())
                    .set(ExtAsyncTask::getFailCount, context.getRecordedFailCount())
                    .set(ExtAsyncTask::getResultSummaryJson, summaryJson)
                    .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : 0)
                    .set(ExtAsyncTask::getLeaseExpireTime, null)
                    .set(ExtAsyncTask::getUpdateTime, finishedAt);
            if (StringUtils.hasText(sealedArtifactKey)) {
                sealCancelCounts
                        .set(ExtAsyncTask::getArtifactObjectKey, sealedArtifactKey)
                        .set(ExtAsyncTask::getArtifactFilename, artifactFilename)
                        .set(ExtAsyncTask::getArtifactContentType, artifactContentType)
                        .set(ExtAsyncTask::getArtifactFileSize, artifactFileSize)
                        .set(ExtAsyncTask::getArtifactExpireTime, artifactExpireTime)
                        .set(ExtAsyncTask::getArtifactCleaned, 0);
            }
            TenantContextHolder.runWithoutTenant(() -> taskMapper.update(null, sealCancelCounts));
        }
    }

    private ActorExecutionCheckDTO verifySecurityBeforeExecution(ExtAsyncTask task, SolidAsyncTaskHandler handler) {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        boolean multiTenant = tenantProps != null && tenantProps.isEnabled();
        if (!multiTenant && !SolidConstants.PLATFORM_TENANT_ID.equals(task.getTenantId())) {
            return ActorExecutionCheckDTO.INACTIVE;
        }
        RemoteTenantService tenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (tenantService == null || !tenantService.isTenantAvailable(task.getTenantId())) {
            return ActorExecutionCheckDTO.INACTIVE;
        }
        RemotePermissionService permissionService = remotePermissionServiceProvider != null
                ? remotePermissionServiceProvider.getIfAvailable()
                : null;
        if (permissionService == null) {
            return ActorExecutionCheckDTO.INACTIVE;
        }
        return permissionService.checkActorExecution(
                task.getOperatorOwnerTenantId(),
                task.getTenantId(),
                task.getOperatorUserId(),
                handler.getRequiredPermission()
        );
    }

    private void concludePendingAsFailed(ExtAsyncTask task, String errorCode, String message) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        boolean sourceCleaned = deleteSourceObjectQuietly(task.getSourceObjectKey());
        int updated = TenantContextHolder.runWithoutTenant(() -> taskMapper.update(
                null,
                Wrappers.<ExtAsyncTask>lambdaUpdate()
                        .eq(ExtAsyncTask::getId, task.getId())
                        .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.PENDING.name())
                        .set(ExtAsyncTask::getStatus, AsyncTaskStatus.FAILED.name())
                        .set(ExtAsyncTask::getErrorCode, errorCode)
                        .set(ExtAsyncTask::getErrorMessage, TaskContextSupport.truncateSingleLine(message, 500))
                        .set(ExtAsyncTask::getStageMessage, "开跑前校验拦截")
                        .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : 0)
                        .set(ExtAsyncTask::getFinishedAt, now)
                        .set(ExtAsyncTask::getUpdateTime, now)
        ));
        if (updated > 0) {
            publishFinishedEventSafely(AsyncTaskFinishedEvent.builder()
                    .tenantId(task.getTenantId())
                    .operatorOwnerTenantId(task.getOperatorOwnerTenantId())
                    .traceId(task.getTraceId())
                    .taskId(task.getId())
                    .operatorUserId(task.getOperatorUserId())
                    .taskCode(task.getTaskCode())
                    .taskName(task.getTaskName())
                    .taskType(AsyncTaskType.valueOf(task.getTaskType()))
                    .finalStatus(AsyncTaskStatus.FAILED)
                    .totalCount(0L)
                    .successCount(0L)
                    .failCount(0L)
                    .hasArtifact(false)
                    .errorMessage(message)
                    .finishedAt(now)
                    .build());
        }
    }

    private void concludePendingAsCancelled(ExtAsyncTask task) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        boolean sourceCleaned = deleteSourceObjectQuietly(task.getSourceObjectKey());
        int updated = TenantContextHolder.runWithoutTenant(() -> taskMapper.update(
                null,
                Wrappers.<ExtAsyncTask>lambdaUpdate()
                        .eq(ExtAsyncTask::getId, task.getId())
                        .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.PENDING.name())
                        .set(ExtAsyncTask::getStatus, AsyncTaskStatus.CANCELLED.name())
                        .set(ExtAsyncTask::getErrorMessage, "任务已取消")
                        .set(ExtAsyncTask::getStageMessage, "任务已取消")
                        .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : 0)
                        .set(ExtAsyncTask::getFinishedAt, now)
                        .set(ExtAsyncTask::getUpdateTime, now)
        ));
        if (updated > 0) {
            publishFinishedEventSafely(AsyncTaskFinishedEvent.builder()
                    .tenantId(task.getTenantId())
                    .operatorOwnerTenantId(task.getOperatorOwnerTenantId())
                    .traceId(task.getTraceId())
                    .taskId(task.getId())
                    .operatorUserId(task.getOperatorUserId())
                    .taskCode(task.getTaskCode())
                    .taskName(task.getTaskName())
                    .taskType(AsyncTaskType.valueOf(task.getTaskType()))
                    .finalStatus(AsyncTaskStatus.CANCELLED)
                    .totalCount(0L)
                    .successCount(0L)
                    .failCount(0L)
                    .hasArtifact(false)
                    .errorMessage("任务已取消")
                    .finishedAt(now)
                    .build());
        }
    }

    private void renewLeaseQuietly(Long taskId) {
        if (shuttingDown.get()) {
            return;
        }
        try {
            LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
            LocalDateTime nextLease = now.plus(properties.getLeaseDuration());
            TenantContextHolder.runWithoutTenant(() -> taskMapper.update(
                    null,
                    Wrappers.<ExtAsyncTask>lambdaUpdate()
                            .eq(ExtAsyncTask::getId, taskId)
                            .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.RUNNING.name())
                            .eq(ExtAsyncTask::getWorkerNode, workerNodeId)
                            .set(ExtAsyncTask::getLeaseExpireTime, nextLease)
                            .set(ExtAsyncTask::getUpdateTime, now)
            ));
        } catch (Exception ex) {
            log.warn("续租异步任务租约异常: taskId={}, error={}", taskId, ex.getMessage());
        }
    }

    private void awaitGracefulDrainAndConvergeStragglers() {
        if (inFlightExecutions.isEmpty()) {
            return;
        }
        Duration gracePeriod = properties.getShutdownGracePeriod();
        long deadlineNanos = System.nanoTime() + Math.max(100L, gracePeriod.toMillis()) * 1_000_000L;
        for (InFlightExecution execution : inFlightExecutions.values()) {
            long remainingMs = Math.max(0L, (deadlineNanos - System.nanoTime()) / 1_000_000L);
            if (remainingMs > 0L) {
                try {
                    execution.completionLatch().await(remainingMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        // 超出停机宽限窗口仍未结束的任务强制标记 FAILED("服务实例重启中断") 并发送线程中断信号
        for (InFlightExecution execution : inFlightExecutions.values()) {
            if (execution.completionLatch().getCount() <= 0L) {
                continue;
            }
            execution.shutdownForcedFailed().set(true);
            execution.workerThread().interrupt();

            ExtAsyncTask task = execution.taskSnapshot();
            ManagedAsyncTaskContext ctx = execution.context();
            LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
            boolean sourceCleaned = deleteSourceObjectQuietly(task.getSourceObjectKey());
            progressStore.evict(task.getId());
            int updated = TenantContextHolder.runWithoutTenant(() -> taskMapper.update(
                    null,
                    Wrappers.<ExtAsyncTask>lambdaUpdate()
                            .eq(ExtAsyncTask::getId, task.getId())
                            .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.RUNNING.name())
                            .eq(ExtAsyncTask::getWorkerNode, workerNodeId)
                            .set(ExtAsyncTask::getStatus, AsyncTaskStatus.FAILED.name())
                            .set(ExtAsyncTask::getErrorMessage, SHUTDOWN_ERROR_MESSAGE)
                            .set(ExtAsyncTask::getStageMessage, SHUTDOWN_ERROR_MESSAGE)
                            .set(ExtAsyncTask::getTotalCount, ctx.getRecordedTotalCount())
                            .set(ExtAsyncTask::getProcessedCount, ctx.getRecordedProcessedCount())
                            .set(ExtAsyncTask::getSuccessCount, ctx.getRecordedSuccessCount())
                            .set(ExtAsyncTask::getFailCount, ctx.getRecordedFailCount())
                            .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : 0)
                            .set(ExtAsyncTask::getLeaseExpireTime, null)
                            .set(ExtAsyncTask::getFinishedAt, now)
                            .set(ExtAsyncTask::getUpdateTime, now)
            ));
            if (updated > 0) {
                publishFinishedEventSafely(AsyncTaskFinishedEvent.builder()
                        .tenantId(task.getTenantId())
                        .operatorOwnerTenantId(task.getOperatorOwnerTenantId())
                        .traceId(task.getTraceId())
                        .taskId(task.getId())
                        .operatorUserId(task.getOperatorUserId())
                        .taskCode(task.getTaskCode())
                        .taskName(task.getTaskName())
                        .taskType(AsyncTaskType.valueOf(task.getTaskType()))
                        .finalStatus(AsyncTaskStatus.FAILED)
                        .totalCount(ctx.getRecordedTotalCount())
                        .successCount(ctx.getRecordedSuccessCount())
                        .failCount(ctx.getRecordedFailCount())
                        .hasArtifact(false)
                        .errorMessage(SHUTDOWN_ERROR_MESSAGE)
                        .finishedAt(now)
                        .build());
            }
        }
    }

    private void deleteArtifactQuietly(String artifactKey) {
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            return;
        }
        try {
            storage.delete(artifactKey);
        } catch (Exception ex) {
            log.warn("清理已取消任务未发布产物异常（已忽略）: artifactKey={}", artifactKey, ex);
        }
    }

    private static boolean isCancellationThrowable(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof TaskCancelledException
                    || cursor instanceof ExcelCancelledException
                    || cursor instanceof InterruptedException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static String extractErrorCode(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof BusinessException be && be.getCode() != null) {
                return String.valueOf(be.getCode());
            }
            cursor = cursor.getCause();
        }
        return "500";
    }

    private static String resolveWorkerNodeId() {
        String host = "node";
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
            // 回退默认节点名
        }
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String raw = host + "-" + suffix;
        return raw.length() > 120 ? raw.substring(0, 120) : raw;
    }

    private record InFlightExecution(
            ExtAsyncTask taskSnapshot,
            ManagedAsyncTaskContext context,
            Thread workerThread,
            CountDownLatch completionLatch,
            AtomicBoolean shutdownForcedFailed
    ) {
    }
}
