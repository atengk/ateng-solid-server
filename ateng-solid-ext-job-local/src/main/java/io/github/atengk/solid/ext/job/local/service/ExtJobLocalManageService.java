package io.github.atengk.solid.ext.job.local.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.job.local.enums.JobStatus;
import io.github.atengk.boot.job.local.enums.JobTenantMode;
import io.github.atengk.boot.job.local.enums.OverlappingStrategy;
import io.github.atengk.boot.job.local.enums.TriggerType;
import io.github.atengk.boot.job.local.model.JobInfo;
import io.github.atengk.boot.job.local.model.JobResult;
import io.github.atengk.boot.job.local.model.LocalJobRuntimeInfo;
import io.github.atengk.boot.job.local.template.LocalJobTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.job.local.entity.ExtJob;
import io.github.atengk.solid.ext.job.local.enums.ExtJobLocalResultCode;
import io.github.atengk.solid.ext.job.local.enums.JobRuntimeStateEnum;
import io.github.atengk.solid.ext.job.local.enums.JobSourceEnum;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import io.github.atengk.solid.ext.job.local.properties.SolidExtJobLocalProperties;
import io.github.atengk.solid.ext.job.local.request.JobCreateRequest;
import io.github.atengk.solid.ext.job.local.request.JobPageQueryRequest;
import io.github.atengk.solid.ext.job.local.request.JobStatusUpdateRequest;
import io.github.atengk.solid.ext.job.local.request.JobTriggerRequest;
import io.github.atengk.solid.ext.job.local.request.JobUpdateRequest;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandler;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandlerRegistry;
import io.github.atengk.solid.ext.job.local.storage.DbJobLogStorageProvider;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalContextSupport;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalParamSupport;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalPlatformAccessSupport;
import io.github.atengk.solid.ext.job.local.vo.CronPreviewVO;
import io.github.atengk.solid.ext.job.local.vo.JobClusterStatusVO;
import io.github.atengk.solid.ext.job.local.vo.JobDetailVO;
import io.github.atengk.solid.ext.job.local.vo.JobHandlerOptionVO;
import io.github.atengk.solid.ext.job.local.vo.JobInfoVO;
import io.github.atengk.solid.ext.job.local.vo.JobTriggerAcceptedVO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.util.StringUtils;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

/**
 * 平台轻量定时任务台账全生命周期管理、异步手动触发、Cron 预演与集群观测业务服务。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
@RequiredArgsConstructor
public class ExtJobLocalManageService {

    private static final Pattern DYNAMIC_JOB_NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{1,99}$");
    private static final int DEFAULT_CRON_PREVIEW_COUNT = 5;
    private static final int MAX_CRON_PREVIEW_COUNT = 20;
    private static final long MIN_PERIOD_MS = 100L;
    private static final long MIN_LOCK_LEASE_MS = 1000L;
    private static final long DEFAULT_LOCK_LEASE_MS = 300_000L;
    private static final long DEFAULT_RETRY_INTERVAL_MS = 1000L;

    private final ExtJobMapper extJobMapper;
    private final LocalJobTemplate localJobTemplate;
    private final SolidLocalJobHandlerRegistry handlerRegistry;
    private final DbJobLogStorageProvider logStorageProvider;
    private final ExtJobLocalPlatformAccessSupport platformAccessSupport;
    private final ExtJobLocalParamSupport paramSupport;
    private final SolidExtJobLocalProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;

    /**
     * 分页查询平台全局定时任务台账（叠加当前节点调度运行态实时观测信息）。
     *
     * @param query 分页与筛选参数
     * @return 定时任务分页视图
     */
    public PageResult<JobInfoVO> pageJobs(JobPageQueryRequest query) {
        platformAccessSupport.requirePlatformAdmin();
        long current = query != null ? query.safeCurrent() : 1L;
        long size = Math.min(
                query != null ? query.safeSize() : 10L,
                ExtJobLocalContextSupport.DEFAULT_MAX_PAGE_SIZE
        );

        String jobNameFilter = query != null ? query.getJobName() : null;
        String sourceFilter = normalizeOptionalSource(query != null ? query.getJobSource() : null);
        String statusFilter = normalizeOptionalStatus(query != null ? query.getStatus() : null);
        String triggerTypeFilter = normalizeOptionalScheduleTriggerType(query != null ? query.getTriggerType() : null);

        LambdaQueryWrapper<ExtJob> wrapper = Wrappers.<ExtJob>lambdaQuery()
                .eq(sourceFilter != null, ExtJob::getJobSource, sourceFilter)
                .eq(statusFilter != null, ExtJob::getStatus, statusFilter)
                .eq(triggerTypeFilter != null, ExtJob::getTriggerType, triggerTypeFilter)
                .orderByAsc(ExtJob::getJobSource)
                .orderByDesc(ExtJob::getId);
        ExtJobLocalContextSupport.applyContainsLike(wrapper, ExtJob::getJobName, jobNameFilter);

        Page<ExtJob> page = TenantContextHolder.runWithoutTenant(() ->
                extJobMapper.selectPage(new Page<>(current, size), wrapper)
        );
        LocalJobRuntimeInfo engineRuntime = resolveSafeEngineRuntimeInfo();
        return ExtJobLocalContextSupport.toPageResult(page, entity -> fillInfoVO(new JobInfoVO(), entity, engineRuntime));
    }

    /**
     * 根据主键查询单条定时任务完整详情。
     *
     * @param id 任务主键
     * @return 定时任务详情视图
     */
    public JobDetailVO getJobDetail(Long id) {
        platformAccessSupport.requirePlatformAdmin();
        ExtJob entity = requireExistingJob(id);
        return toDetailVO(entity);
    }

    /**
     * 新增白名单动态定时任务并即时装载至调度引擎，触发跨副本 {@code RELOAD} 同步。
     *
     * @param request 新增任务请求体
     * @return 新建任务雪花主键
     */
    public Long createJob(JobCreateRequest request) {
        ExtJobLocalPlatformAccessSupport.PlatformActor actor = platformAccessSupport.requirePlatformAdmin();
        String jobName = request.getJobName() != null ? request.getJobName().trim() : "";
        if (!DYNAMIC_JOB_NAME_PATTERN.matcher(jobName).matches()) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "动态任务名称格式不合法");
        }
        String handlerCode = requireRegisteredHandlerCode(request.getHandlerCode());
        TriggerSpec triggerSpec = validateAndResolveTriggerSpec(
                request.getTriggerType(),
                request.getCronExpression(),
                request.getFixedRateMs(),
                request.getFixedDelayMs()
        );
        OverlappingStrategy strategy = parseStrategyOrDefault(request.getStrategy(), OverlappingStrategy.DISCARD);
        JobTenantMode tenantMode = parseTenantModeOrDefault(request.getTenantMode(), JobTenantMode.IGNORE);
        JobStatus status = triggerSpec.triggerType() == TriggerType.MANUAL
                ? JobStatus.RUNNING
                : parseStatusOrDefault(request.getStatus(), JobStatus.RUNNING);
        String normalizedZone = normalizeOptionalZone(request.getZone());
        Integer clusterLockAutoRenew = request.getClusterLockAutoRenew() == null
                ? null
                : (Boolean.TRUE.equals(request.getClusterLockAutoRenew()) ? 1 : 0);
        String sanitizedDefaultParams = paramSupport.sanitizeAndNormalizeJson(
                request.getDefaultParams(),
                properties.getMaxParamsLength()
        );

        TenantContextHolder.runWithoutTenant(() -> {
            ExtJob duplicate = selectActiveByJobName(jobName);
            if (duplicate != null) {
                throw new BusinessException(ExtJobLocalResultCode.JOB_NAME_EXISTS);
            }
        });

        LocalDateTime now = LocalDateTime.now();
        String operator = String.valueOf(actor.userId());
        ExtJob entity = new ExtJob();
        entity.setJobName(jobName);
        entity.setJobSource(JobSourceEnum.DYNAMIC.getCode());
        entity.setHandlerCode(handlerCode);
        entity.setTriggerType(triggerSpec.triggerType().name());
        entity.setCronExpression(triggerSpec.cronExpression());
        entity.setFixedRateMs(triggerSpec.fixedRateMs());
        entity.setFixedDelayMs(triggerSpec.fixedDelayMs());
        entity.setInitialDelayMs(request.getInitialDelayMs());
        entity.setStrategy(strategy.name());
        entity.setTimeoutMs(request.getTimeoutMs());
        entity.setMaxRetries(request.getMaxRetries() != null ? request.getMaxRetries() : 0);
        entity.setRetryIntervalMs(request.getRetryIntervalMs() != null
                ? request.getRetryIntervalMs()
                : DEFAULT_RETRY_INTERVAL_MS);
        entity.setClusterLock(Boolean.TRUE.equals(request.getClusterLock()) ? 1 : 0);
        entity.setClusterLockLeaseMs(request.getClusterLockLeaseMs() != null
                ? request.getClusterLockLeaseMs()
                : DEFAULT_LOCK_LEASE_MS);
        entity.setClusterLockMinHoldMs(request.getClusterLockMinHoldMs());
        entity.setZone(normalizedZone);
        entity.setClusterLockAutoRenew(clusterLockAutoRenew);
        entity.setTenantMode(tenantMode.name());
        entity.setTenantConcurrency(request.getTenantConcurrency() != null ? request.getTenantConcurrency() : 1);
        entity.setStatus(status.name());
        entity.setDescription(ExtJobLocalContextSupport.trimToNull(request.getDescription()));
        entity.setDefaultParams(sanitizedDefaultParams);
        entity.setRemark(ExtJobLocalContextSupport.trimToNull(request.getRemark()));
        entity.setCreateBy(operator);
        entity.setCreateTime(now);
        entity.setUpdateBy(operator);
        entity.setUpdateTime(now);
        entity.setDeleted(0L);

        try {
            TenantContextHolder.runWithoutTenant(() -> extJobMapper.insert(entity));
        } catch (DuplicateKeyException dupEx) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_NAME_EXISTS, dupEx);
        }

        boolean reloaded = localJobTemplate.reload(jobName);
        if (!reloaded) {
            log.warn("动态定时任务 [{}] 落库成功但引擎重载返回 false（可能尚未启用本地调度或同步句柄缺失）", jobName);
        }
        return entity.getId();
    }

    /**
     * 修改定时任务（严格按 {@code STATIC} 与 {@code DYNAMIC} 分层校验受保护字段与底层同步途径）。
     *
     * @param id      任务主键
     * @param request 修改请求体
     */
    public void updateJob(Long id, JobUpdateRequest request) {
        ExtJobLocalPlatformAccessSupport.PlatformActor actor = platformAccessSupport.requirePlatformAdmin();
        ExtJob existing = requireExistingJob(id);

        if (StringUtils.hasText(request.getJobName())
                && !existing.getJobName().equals(request.getJobName().trim())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_NAME_IMMUTABLE);
        }

        if (JobSourceEnum.STATIC.getCode().equals(existing.getJobSource())) {
            updateStaticJob(existing, request, String.valueOf(actor.userId()));
            return;
        }
        updateDynamicJob(existing, request, String.valueOf(actor.userId()));
    }

    /**
     * 批量逻辑删除定时任务，并注销调度引擎实例；遇仍正常注册的 {@code STATIC} 任务整批拒绝。
     *
     * @param ids 逗号分隔雪花主键串
     */
    public void deleteJobs(String ids) {
        platformAccessSupport.requirePlatformAdmin();
        List<Long> idList = ExtJobLocalContextSupport.parseBatchDeleteIds(ids, properties.getBatchDeleteMaxSize());

        List<ExtJob> matched = TenantContextHolder.runWithoutTenant(() ->
                extJobMapper.selectList(Wrappers.<ExtJob>lambdaQuery().in(ExtJob::getId, idList))
        );
        if (matched == null || matched.size() != idList.size()) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_NOT_FOUND);
        }

        for (ExtJob item : matched) {
            if (JobSourceEnum.STATIC.getCode().equals(item.getJobSource())
                    && localJobTemplate.exists(item.getJobName())) {
                throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_DELETE_FORBIDDEN);
            }
        }

        TenantContextHolder.runWithoutTenant(() ->
                extJobMapper.delete(Wrappers.<ExtJob>lambdaQuery().in(ExtJob::getId, idList))
        );
        for (ExtJob item : matched) {
            if (localJobTemplate.exists(item.getJobName())) {
                localJobTemplate.remove(item.getJobName());
            }
        }
    }

    /**
     * 切换定时任务运行态（{@code RUNNING} / {@code PAUSED}）；孤儿态禁止操作。
     *
     * @param id      任务主键
     * @param request 目标状态请求体
     */
    public void updateStatus(Long id, JobStatusUpdateRequest request) {
        ExtJobLocalPlatformAccessSupport.PlatformActor actor = platformAccessSupport.requirePlatformAdmin();
        ExtJob existing = requireExistingJob(id);
        JobStatus targetStatus = parseStatusOrDefault(request.getStatus(), null);
        if (targetStatus == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的目标状态: " + request.getStatus());
        }
        if (TriggerType.MANUAL.name().equalsIgnoreCase(existing.getTriggerType())) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "纯手动任务不支持启停调度切换");
        }

        if (resolveRuntimeState(existing) != JobRuntimeStateEnum.REGISTERED) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_RUNTIME_UNAVAILABLE);
        }

        String jobName = existing.getJobName();
        String operator = String.valueOf(actor.userId());
        if (targetStatus == JobStatus.PAUSED) {
            if (!localJobTemplate.pause(jobName)) {
                updateDatabaseStatusOnly(existing.getId(), JobStatus.PAUSED, operator);
            }
            return;
        }

        JobInfo runtimeInfo = localJobTemplate.getJob(jobName);
        if (runtimeInfo != null && runtimeInfo.getStatus() == JobStatus.PAUSED) {
            localJobTemplate.resume(jobName);
        } else {
            updateDatabaseStatusOnly(existing.getId(), JobStatus.RUNNING, operator);
        }
    }

    /**
     * 校验参数并委托底座受管 Worker 池异步触发单次手动执行，完整透传四维上下文并立即返回受理回执（满队抛 {@code 114009}）。
     *
     * @param id      任务主键
     * @param request 触发入参（允许为 {@code null}）
     * @return 手动触发受理回执
     */
    public JobTriggerAcceptedVO triggerJob(Long id, JobTriggerRequest request) {
        ExtJobLocalPlatformAccessSupport.PlatformActor actor = platformAccessSupport.requirePlatformAdmin();
        ExtJob existing = requireExistingJob(id);
        if (resolveRuntimeState(existing) != JobRuntimeStateEnum.REGISTERED) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_RUNTIME_UNAVAILABLE);
        }

        String rawParams = request != null ? request.getParams() : null;
        Map<String, Object> sanitizedParams = paramSupport.parseSanitizedMap(
                rawParams,
                properties.getMaxParamsLength()
        );
        Long targetTenantId = resolveEffectiveTargetTenantId(
                existing,
                request != null ? request.getTargetTenantId() : null
        );

        String jobName = existing.getJobName();
        LocalDateTime triggerTime = LocalDateTime.now();
        CompletableFuture<JobResult> future;
        try {
            // 同步包裹用户与目标租户上下文后调用底座异步触发，由底层 AsyncContext.wrap 捕获四维上下文
            future = UserContextHolder.runWithUser(actor.userId(), () ->
                    TenantContextHolder.runWithTenant(targetTenantId, () ->
                            localJobTemplate.triggerAsync(jobName, sanitizedParams)
                    )
            );
        } catch (RejectedExecutionException ex) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_QUEUE_FULL, ex);
        }

        if (future != null) {
            future.whenComplete((result, ex) -> {
                if (ex != null) {
                    log.warn("手动异步触发任务执行异常: jobName={}, reason={}", jobName, ex.getMessage());
                }
            });
        }

        return JobTriggerAcceptedVO.builder()
                .jobId(existing.getId())
                .jobName(jobName)
                .triggerTime(triggerTime)
                .accepted(true)
                .build();
    }

    /**
     * 查询当前节点已注册的白名单任务处理器清单。
     *
     * @return 处理器下拉选项列表
     */
    public List<JobHandlerOptionVO> listHandlers() {
        platformAccessSupport.requirePlatformAdmin();
        List<SolidLocalJobHandler> handlers = handlerRegistry.listHandlers();
        if (handlers.isEmpty()) {
            return Collections.emptyList();
        }
        return handlers.stream()
                .map(handler -> JobHandlerOptionVO.builder()
                        .handlerCode(handler.getHandlerCode())
                        .displayName(handler.getDisplayName())
                        .description(handler.getDescription())
                        .defaultParamsExample(handler.getDefaultParamsExample())
                        .build())
                .toList();
    }

    /**
     * 校验并预演指定 Cron 表达式未来 N 次触发时间。
     *
     * @param cron  标准 Spring 6 位 Cron 表达式
     * @param count 预演条数（为空默认 5，范围 1~20）
     * @return Cron 预演结果
     */
    public CronPreviewVO previewCron(String cron, Integer count) {
        return previewCron(cron, count, null);
    }

    /**
     * 按目标时区（或引擎全局默认时区）校验并预演指定 Cron 表达式未来 N 次触发时间。
     *
     * @param cron  标准 Spring 6 位 Cron 表达式
     * @param count 预演条数（为空默认 5，范围 1~20）
     * @param zone  可选 IANA 时区标识（为空时回落调度引擎全局默认时区）
     * @return Cron 预演结果
     */
    public CronPreviewVO previewCron(String cron, Integer count, String zone) {
        platformAccessSupport.requirePlatformAdmin();
        String trimmedCron = ExtJobLocalContextSupport.trimToNull(cron);
        if (trimmedCron == null || !localJobTemplate.isValidCron(trimmedCron)) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_INVALID);
        }
        int effectiveCount = count != null ? count : DEFAULT_CRON_PREVIEW_COUNT;
        if (effectiveCount < 1 || effectiveCount > MAX_CRON_PREVIEW_COUNT) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "Cron 预演次数必须介于 1 与 20 之间");
        }

        ZoneId targetZoneId;
        String trimmedZone = ExtJobLocalContextSupport.trimToNull(zone);
        if (trimmedZone != null) {
            targetZoneId = parseZoneIdStrict(trimmedZone);
        } else {
            targetZoneId = resolveEngineZoneId(resolveSafeEngineRuntimeInfo());
        }

        List<Instant> instants = localJobTemplate.getNextExecutionTimes(
                trimmedCron,
                effectiveCount,
                Instant.now(),
                targetZoneId
        );
        List<LocalDateTime> previewTimes = instants == null
                ? Collections.emptyList()
                : instants.stream().map(instant -> LocalDateTime.ofInstant(instant, targetZoneId)).toList();
        return CronPreviewVO.builder()
                .valid(true)
                .zone(targetZoneId.getId())
                .nextExecutionTimes(previewTimes)
                .build();
    }

    /**
     * 获取当前节点统一调度运行态自省快照与异步日志队列健康状态。
     *
     * @return 集群与节点运行态快照
     */
    public JobClusterStatusVO getClusterStatus() {
        platformAccessSupport.requirePlatformAdmin();
        LocalJobRuntimeInfo runtime = resolveSafeEngineRuntimeInfo();
        String lockProvider = StringUtils.hasText(runtime.getClusterLockProvider())
                ? runtime.getClusterLockProvider()
                : "NONE";
        String syncProvider = StringUtils.hasText(runtime.getClusterSyncProvider())
                ? runtime.getClusterSyncProvider()
                : "NOOP";

        return JobClusterStatusVO.builder()
                .nodeId(runtime.getNodeId() != null ? runtime.getNodeId() : "")
                .namespace(runtime.getNamespace() != null ? runtime.getNamespace() : "")
                .zone(StringUtils.hasText(runtime.getZone()) ? runtime.getZone() : ZoneId.systemDefault().getId())
                .clusterLockEnabled(runtime.isClusterLockEnabled())
                .clusterLockType(lockProvider)
                .clusterLockAutoRenew(runtime.isClusterLockAutoRenew())
                .clusterSyncEnabled(runtime.isClusterSyncEnabled())
                .clusterSyncProvider(syncProvider)
                .clusterSyncTopic(runtime.getClusterSyncTopic() != null ? runtime.getClusterSyncTopic() : "")
                .workerMode(StringUtils.hasText(runtime.getWorkerMode()) ? runtime.getWorkerMode() : "AUTO")
                .activeExecutionCount(runtime.getActiveExecutionCount())
                .registeredJobCount(runtime.getRegisteredJobCount())
                .asyncLogQueueSize(logStorageProvider.getQueueSize())
                .asyncLogQueueCapacity(logStorageProvider.getQueueCapacity())
                .asyncLogDroppedCount(logStorageProvider.getDroppedCount())
                .build();
    }

    private void updateStaticJob(ExtJob existing, JobUpdateRequest request, String operator) {
        if (resolveRuntimeState(existing) != JobRuntimeStateEnum.REGISTERED) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_RUNTIME_UNAVAILABLE);
        }
        assertStaticProtectedFieldsUntouched(existing, request);

        String targetTriggerType = StringUtils.hasText(request.getTriggerType())
                ? request.getTriggerType().trim()
                : existing.getTriggerType();
        String targetCron = request.getCronExpression() != null
                ? request.getCronExpression()
                : existing.getCronExpression();
        Long targetFixedRate = request.getFixedRateMs() != null
                ? request.getFixedRateMs()
                : existing.getFixedRateMs();
        Long targetFixedDelay = request.getFixedDelayMs() != null
                ? request.getFixedDelayMs()
                : existing.getFixedDelayMs();
        TriggerSpec triggerSpec = validateAndResolveTriggerSpec(
                targetTriggerType,
                targetCron,
                targetFixedRate,
                targetFixedDelay
        );

        JobStatus targetStatus = StringUtils.hasText(request.getStatus())
                ? parseStatusOrDefault(request.getStatus(), null)
                : JobStatus.valueOf(existing.getStatus());
        if (targetStatus == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的任务状态: " + request.getStatus());
        }
        if (triggerSpec.triggerType() == TriggerType.MANUAL
                && StringUtils.hasText(request.getStatus())
                && targetStatus != JobStatus.RUNNING) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "纯手动任务不支持启停调度切换");
        }

        String targetDescription = request.getDescription() != null
                ? ExtJobLocalContextSupport.trimToNull(request.getDescription())
                : existing.getDescription();
        String targetRemark = request.getRemark() != null
                ? ExtJobLocalContextSupport.trimToNull(request.getRemark())
                : existing.getRemark();

        // 1. 静态任务仅落库非调度描述列（严格禁止对 STATIC 任务调用 reload）
        TenantContextHolder.runWithoutTenant(() ->
                extJobMapper.update(
                        null,
                        Wrappers.<ExtJob>lambdaUpdate()
                                .eq(ExtJob::getId, existing.getId())
                                .set(ExtJob::getDescription, targetDescription)
                                .set(ExtJob::getRemark, targetRemark)
                                .set(ExtJob::getUpdateBy, operator)
                                .set(ExtJob::getUpdateTime, LocalDateTime.now())
                )
        );

        // 2. 触发周期变更通过对应 update* 增量下发底座（底座自动写回仓储并向集群广播）
        String jobName = existing.getJobName();
        boolean triggerChanged = !Objects.equals(existing.getTriggerType(), triggerSpec.triggerType().name())
                || !Objects.equals(existing.getCronExpression(), triggerSpec.cronExpression())
                || !Objects.equals(existing.getFixedRateMs(), triggerSpec.fixedRateMs())
                || !Objects.equals(existing.getFixedDelayMs(), triggerSpec.fixedDelayMs());
        if (triggerChanged) {
            switch (triggerSpec.triggerType()) {
                case CRON -> localJobTemplate.updateCron(jobName, triggerSpec.cronExpression());
                case FIXED_RATE -> localJobTemplate.updateFixedRate(jobName, Duration.ofMillis(triggerSpec.fixedRateMs()));
                case FIXED_DELAY -> localJobTemplate.updateFixedDelay(jobName, Duration.ofMillis(triggerSpec.fixedDelayMs()));
                case MANUAL -> throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_INVALID);
            }
        }

        // 3. 启停状态切换通过 pause / resume 同步本机与集群节点
        JobInfo runtimeInfo = localJobTemplate.getJob(jobName);
        JobStatus currentStatus = runtimeInfo != null && runtimeInfo.getStatus() != null
                ? runtimeInfo.getStatus()
                : JobStatus.valueOf(existing.getStatus());
        if (targetStatus != currentStatus) {
            if (targetStatus == JobStatus.PAUSED) {
                localJobTemplate.pause(jobName);
            } else {
                localJobTemplate.resume(jobName);
            }
        }
    }

    private void updateDynamicJob(ExtJob existing, JobUpdateRequest request, String operator) {
        String handlerCode = StringUtils.hasText(request.getHandlerCode())
                ? requireRegisteredHandlerCode(request.getHandlerCode())
                : requireRegisteredHandlerCode(existing.getHandlerCode());

        String targetTriggerType = StringUtils.hasText(request.getTriggerType())
                ? request.getTriggerType().trim()
                : existing.getTriggerType();
        String targetCron = resolveUpdatedCron(existing, request, targetTriggerType);
        Long targetRate = resolveUpdatedPeriod(existing.getFixedRateMs(), request.getFixedRateMs(), existing.getTriggerType(), targetTriggerType, TriggerType.FIXED_RATE);
        Long targetDelay = resolveUpdatedPeriod(existing.getFixedDelayMs(), request.getFixedDelayMs(), existing.getTriggerType(), targetTriggerType, TriggerType.FIXED_DELAY);
        TriggerSpec triggerSpec = validateAndResolveTriggerSpec(targetTriggerType, targetCron, targetRate, targetDelay);

        OverlappingStrategy strategy = StringUtils.hasText(request.getStrategy())
                ? parseStrategyOrDefault(request.getStrategy(), null)
                : OverlappingStrategy.valueOf(existing.getStrategy());
        if (strategy == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的并发策略: " + request.getStrategy());
        }

        JobTenantMode tenantMode = StringUtils.hasText(request.getTenantMode())
                ? parseTenantModeOrDefault(request.getTenantMode(), null)
                : JobTenantMode.valueOf(existing.getTenantMode());
        if (tenantMode == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的多租户模态: " + request.getTenantMode());
        }

        JobStatus status = triggerSpec.triggerType() == TriggerType.MANUAL
                ? JobStatus.RUNNING
                : (StringUtils.hasText(request.getStatus())
                        ? parseStatusOrDefault(request.getStatus(), null)
                        : JobStatus.valueOf(existing.getStatus()));
        if (status == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的任务状态: " + request.getStatus());
        }

        String targetZone = resolveZoneUpdate(request.getZone(), existing.getZone());
        Integer targetClusterLockAutoRenew = resolveClusterLockAutoRenewUpdate(
                request.getClusterLockAutoRenew(),
                request.getClearClusterLockAutoRenew(),
                existing.getClusterLockAutoRenew()
        );

        String sanitizedDefaultParams = request.getDefaultParams() != null
                ? paramSupport.sanitizeAndNormalizeJson(request.getDefaultParams(), properties.getMaxParamsLength())
                : existing.getDefaultParams();
        Long clusterLockLeaseMs = request.getClusterLockLeaseMs() != null
                ? request.getClusterLockLeaseMs()
                : existing.getClusterLockLeaseMs();
        if (clusterLockLeaseMs == null || clusterLockLeaseMs < MIN_LOCK_LEASE_MS) {
            clusterLockLeaseMs = DEFAULT_LOCK_LEASE_MS;
        }
        Long retryIntervalMs = request.getRetryIntervalMs() != null
                ? request.getRetryIntervalMs()
                : existing.getRetryIntervalMs();
        if (retryIntervalMs == null || retryIntervalMs < MIN_PERIOD_MS) {
            retryIntervalMs = DEFAULT_RETRY_INTERVAL_MS;
        }
        Integer clusterLock = request.getClusterLock() != null
                ? (Boolean.TRUE.equals(request.getClusterLock()) ? 1 : 0)
                : existing.getClusterLock();
        Integer tenantConcurrency = request.getTenantConcurrency() != null
                ? request.getTenantConcurrency()
                : existing.getTenantConcurrency();
        String description = request.getDescription() != null
                ? ExtJobLocalContextSupport.trimToNull(request.getDescription())
                : existing.getDescription();
        String remark = request.getRemark() != null
                ? ExtJobLocalContextSupport.trimToNull(request.getRemark())
                : existing.getRemark();

        Long finalRetryIntervalMs = retryIntervalMs;
        Long finalClusterLockLeaseMs = clusterLockLeaseMs;
        TenantContextHolder.runWithoutTenant(() ->
                extJobMapper.update(
                        null,
                        Wrappers.<ExtJob>lambdaUpdate()
                                .eq(ExtJob::getId, existing.getId())
                                .set(ExtJob::getHandlerCode, handlerCode)
                                .set(ExtJob::getTriggerType, triggerSpec.triggerType().name())
                                .set(ExtJob::getCronExpression, triggerSpec.cronExpression())
                                .set(ExtJob::getFixedRateMs, triggerSpec.fixedRateMs())
                                .set(ExtJob::getFixedDelayMs, triggerSpec.fixedDelayMs())
                                .set(ExtJob::getInitialDelayMs, request.getInitialDelayMs() != null
                                        ? request.getInitialDelayMs()
                                        : existing.getInitialDelayMs())
                                .set(ExtJob::getStrategy, strategy.name())
                                .set(ExtJob::getTimeoutMs, request.getTimeoutMs() != null
                                        ? request.getTimeoutMs()
                                        : existing.getTimeoutMs())
                                .set(ExtJob::getMaxRetries, request.getMaxRetries() != null
                                        ? request.getMaxRetries()
                                        : existing.getMaxRetries())
                                .set(ExtJob::getRetryIntervalMs, finalRetryIntervalMs)
                                .set(ExtJob::getClusterLock, clusterLock)
                                .set(ExtJob::getClusterLockLeaseMs, finalClusterLockLeaseMs)
                                .set(ExtJob::getClusterLockMinHoldMs, request.getClusterLockMinHoldMs() != null
                                        ? request.getClusterLockMinHoldMs()
                                        : existing.getClusterLockMinHoldMs())
                                .set(ExtJob::getZone, targetZone)
                                .set(ExtJob::getClusterLockAutoRenew, targetClusterLockAutoRenew)
                                .set(ExtJob::getTenantMode, tenantMode.name())
                                .set(ExtJob::getTenantConcurrency, tenantConcurrency)
                                .set(ExtJob::getStatus, status.name())
                                .set(ExtJob::getDescription, description)
                                .set(ExtJob::getDefaultParams, sanitizedDefaultParams)
                                .set(ExtJob::getRemark, remark)
                                .set(ExtJob::getUpdateBy, operator)
                                .set(ExtJob::getUpdateTime, LocalDateTime.now())
                )
        );

        localJobTemplate.reload(existing.getJobName());
    }

    private static void assertStaticProtectedFieldsUntouched(ExtJob existing, JobUpdateRequest request) {
        if (StringUtils.hasText(request.getHandlerCode())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (StringUtils.hasText(request.getDefaultParams())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getInitialDelayMs() != null
                && !Objects.equals(request.getInitialDelayMs(), existing.getInitialDelayMs())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (StringUtils.hasText(request.getStrategy())
                && !existing.getStrategy().equals(request.getStrategy().trim().toUpperCase())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getTimeoutMs() != null
                && !Objects.equals(request.getTimeoutMs(), existing.getTimeoutMs())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getMaxRetries() != null
                && !Objects.equals(request.getMaxRetries(), existing.getMaxRetries())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getRetryIntervalMs() != null
                && !Objects.equals(request.getRetryIntervalMs(), existing.getRetryIntervalMs())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getClusterLock() != null
                && request.getClusterLock().booleanValue() != Integer.valueOf(1).equals(existing.getClusterLock())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getClusterLockLeaseMs() != null
                && !Objects.equals(request.getClusterLockLeaseMs(), existing.getClusterLockLeaseMs())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getClusterLockMinHoldMs() != null
                && !Objects.equals(request.getClusterLockMinHoldMs(), existing.getClusterLockMinHoldMs())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        boolean existingManual = TriggerType.MANUAL.name().equalsIgnoreCase(existing.getTriggerType());
        String requestedTriggerType = ExtJobLocalContextSupport.trimUpperToNull(request.getTriggerType());
        if (requestedTriggerType != null && (existingManual != TriggerType.MANUAL.name().equals(requestedTriggerType))) {
            throw new BusinessException(
                    ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY,
                    "静态任务不支持在纯手动与周期调度之间切换"
            );
        }
        if (request.getZone() != null) {
            String requestedZone = ExtJobLocalContextSupport.trimToNull(request.getZone());
            if (!Objects.equals(requestedZone, existing.getZone())) {
                throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
            }
        }
        if (Boolean.TRUE.equals(request.getClearClusterLockAutoRenew())
                && existing.getClusterLockAutoRenew() != null) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getClusterLockAutoRenew() != null) {
            Integer requestedAutoRenew = Boolean.TRUE.equals(request.getClusterLockAutoRenew()) ? 1 : 0;
            if (!Objects.equals(requestedAutoRenew, existing.getClusterLockAutoRenew())) {
                throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
            }
        }
        if (StringUtils.hasText(request.getTenantMode())
                && !existing.getTenantMode().equals(request.getTenantMode().trim().toUpperCase())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
        if (request.getTenantConcurrency() != null
                && !Objects.equals(request.getTenantConcurrency(), existing.getTenantConcurrency())) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_STATIC_FIELD_READONLY);
        }
    }

    private Long resolveEffectiveTargetTenantId(ExtJob existing, Long requestedTargetTenantId) {
        SolidTenantProperties tenantProps = tenantPropertiesProvider.getIfAvailable();
        boolean multiTenantEnabled = tenantProps != null && tenantProps.isEnabled();
        if (multiTenantEnabled
                && JobSourceEnum.DYNAMIC.getCode().equals(existing.getJobSource())
                && JobTenantMode.PARAM.name().equals(existing.getTenantMode())) {
            if (requestedTargetTenantId == null || requestedTargetTenantId < 0L) {
                throw new BusinessException(ExtJobLocalResultCode.JOB_TARGET_TENANT_INVALID);
            }
            RemoteTenantService remoteTenantService = remoteTenantServiceProvider.getIfAvailable();
            if (remoteTenantService == null || !remoteTenantService.isTenantAvailable(requestedTargetTenantId)) {
                throw new BusinessException(ExtJobLocalResultCode.JOB_TARGET_TENANT_INVALID);
            }
            return requestedTargetTenantId;
        }
        return SolidConstants.PLATFORM_TENANT_ID;
    }

    private String requireRegisteredHandlerCode(String rawHandlerCode) {
        String trimmed = ExtJobLocalContextSupport.trimToNull(rawHandlerCode);
        if (trimmed == null || !handlerRegistry.contains(trimmed)) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_HANDLER_NOT_FOUND);
        }
        return trimmed;
    }

    private TriggerSpec validateAndResolveTriggerSpec(
            String rawTriggerType,
            String cronExpression,
            Long fixedRateMs,
            Long fixedDelayMs
    ) {
        String normalizedType = ExtJobLocalContextSupport.trimUpperToNull(rawTriggerType);
        if (normalizedType == null) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_INVALID);
        }
        TriggerType triggerType;
        try {
            triggerType = TriggerType.valueOf(normalizedType);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_INVALID, ex);
        }
        return switch (triggerType) {
            case CRON -> {
                String trimmedCron = ExtJobLocalContextSupport.trimToNull(cronExpression);
                if (trimmedCron == null || !localJobTemplate.isValidCron(trimmedCron)) {
                    throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_INVALID);
                }
                yield new TriggerSpec(TriggerType.CRON, trimmedCron, null, null);
            }
            case FIXED_RATE -> {
                if (fixedRateMs == null || fixedRateMs < MIN_PERIOD_MS) {
                    throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_INVALID);
                }
                yield new TriggerSpec(TriggerType.FIXED_RATE, null, fixedRateMs, null);
            }
            case FIXED_DELAY -> {
                if (fixedDelayMs == null || fixedDelayMs < MIN_PERIOD_MS) {
                    throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_INVALID);
                }
                yield new TriggerSpec(TriggerType.FIXED_DELAY, null, null, fixedDelayMs);
            }
            case MANUAL -> new TriggerSpec(TriggerType.MANUAL, null, null, null);
        };
    }

    private ExtJob requireExistingJob(Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_NOT_FOUND);
        }
        ExtJob entity = TenantContextHolder.runWithoutTenant(() -> extJobMapper.selectById(id));
        if (entity == null) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_NOT_FOUND);
        }
        return entity;
    }

    private ExtJob selectActiveByJobName(String jobName) {
        return extJobMapper.selectOne(
                Wrappers.<ExtJob>lambdaQuery()
                        .eq(ExtJob::getJobName, jobName)
                        .last("LIMIT 1")
        );
    }

    private void updateDatabaseStatusOnly(Long id, JobStatus targetStatus, String operator) {
        TenantContextHolder.runWithoutTenant(() ->
                extJobMapper.update(
                        null,
                        Wrappers.<ExtJob>lambdaUpdate()
                                .eq(ExtJob::getId, id)
                                .set(ExtJob::getStatus, targetStatus.name())
                                .set(ExtJob::getUpdateBy, operator)
                                .set(ExtJob::getUpdateTime, LocalDateTime.now())
                )
        );
    }

    private JobRuntimeStateEnum resolveRuntimeState(ExtJob entity) {
        boolean registered = localJobTemplate.exists(entity.getJobName());
        if (JobSourceEnum.STATIC.getCode().equals(entity.getJobSource())) {
            return registered ? JobRuntimeStateEnum.REGISTERED : JobRuntimeStateEnum.UNREGISTERED;
        }
        if (!handlerRegistry.contains(entity.getHandlerCode()) || !registered) {
            return JobRuntimeStateEnum.MISSING_HANDLER;
        }
        return JobRuntimeStateEnum.REGISTERED;
    }

    private <T extends JobInfoVO> T fillInfoVO(T vo, ExtJob entity, LocalJobRuntimeInfo engineRuntime) {
        String jobName = entity.getJobName();
        JobInfo runtimeInfo = localJobTemplate.getJob(jobName);
        JobRuntimeStateEnum runtimeState = resolveRuntimeState(entity);
        String handlerDisplayName = null;
        if (StringUtils.hasText(entity.getHandlerCode())) {
            handlerDisplayName = handlerRegistry.findHandler(entity.getHandlerCode())
                    .map(SolidLocalJobHandler::getDisplayName)
                    .orElse(null);
        }

        Boolean configuredAutoRenew = entity.getClusterLockAutoRenew() == null
                ? null
                : Integer.valueOf(1).equals(entity.getClusterLockAutoRenew());
        String effectiveZone = runtimeInfo != null && StringUtils.hasText(runtimeInfo.getZone())
                ? runtimeInfo.getZone()
                : (StringUtils.hasText(entity.getZone()) ? entity.getZone() : engineRuntime.getZone());
        Boolean effectiveAutoRenew = runtimeInfo != null
                ? runtimeInfo.isClusterLockAutoRenew()
                : (configuredAutoRenew != null ? configuredAutoRenew : engineRuntime.isClusterLockAutoRenew());
        boolean manualJob = TriggerType.MANUAL.name().equalsIgnoreCase(entity.getTriggerType());

        vo.setId(entity.getId());
        vo.setJobName(jobName);
        vo.setJobSource(entity.getJobSource());
        vo.setHandlerCode(entity.getHandlerCode());
        vo.setHandlerDisplayName(handlerDisplayName);
        vo.setTriggerType(entity.getTriggerType());
        vo.setCronExpression(entity.getCronExpression());
        vo.setFixedRateMs(entity.getFixedRateMs());
        vo.setFixedDelayMs(entity.getFixedDelayMs());
        vo.setStatus(entity.getStatus());
        vo.setRuntimeState(runtimeState.getCode());
        vo.setClusterLock(Integer.valueOf(1).equals(entity.getClusterLock()));
        vo.setZone(entity.getZone());
        vo.setEffectiveZone(effectiveZone);
        vo.setClusterLockAutoRenew(configuredAutoRenew);
        vo.setEffectiveClusterLockAutoRenew(effectiveAutoRenew);
        vo.setTenantMode(entity.getTenantMode());
        vo.setDescription(entity.getDescription());
        vo.setNextExecutionTime(!manualJob && runtimeInfo != null && runtimeState == JobRuntimeStateEnum.REGISTERED
                ? ExtJobLocalContextSupport.toLocalDateTime(runtimeInfo.getNextExecutionTime())
                : null);
        vo.setExecuting(localJobTemplate.isExecuting(jobName));
        vo.setClusterLocked(localJobTemplate.isClusterLocked(jobName));
        vo.setLastFireTime(entity.getLastFireTime());
        vo.setLastFinishTime(entity.getLastFinishTime());
        vo.setLastDurationMs(entity.getLastDurationMs());
        vo.setLastStatus(entity.getLastStatus());
        vo.setLastTraceId(entity.getLastTraceId());
        vo.setLastResultMsg(entity.getLastResultMsg());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    private JobDetailVO toDetailVO(ExtJob entity) {
        JobDetailVO vo = fillInfoVO(new JobDetailVO(), entity, resolveSafeEngineRuntimeInfo());
        vo.setInitialDelayMs(entity.getInitialDelayMs());
        vo.setStrategy(entity.getStrategy());
        vo.setTimeoutMs(entity.getTimeoutMs());
        vo.setMaxRetries(entity.getMaxRetries());
        vo.setRetryIntervalMs(entity.getRetryIntervalMs());
        vo.setClusterLockLeaseMs(entity.getClusterLockLeaseMs());
        vo.setClusterLockMinHoldMs(entity.getClusterLockMinHoldMs());
        vo.setFallbackMethod(entity.getFallbackMethod());
        vo.setTenantConcurrency(entity.getTenantConcurrency());
        vo.setDefaultParams(entity.getDefaultParams());
        vo.setRemark(entity.getRemark());
        vo.setCreateBy(entity.getCreateBy());
        vo.setUpdateBy(entity.getUpdateBy());
        return vo;
    }

    private LocalJobRuntimeInfo resolveSafeEngineRuntimeInfo() {
        LocalJobRuntimeInfo runtimeInfo = localJobTemplate.getRuntimeInfo();
        if (runtimeInfo != null) {
            return runtimeInfo;
        }
        return LocalJobRuntimeInfo.builder()
                .nodeId("")
                .namespace("")
                .zone(ZoneId.systemDefault().getId())
                .clusterLockEnabled(false)
                .clusterLockProvider("NONE")
                .clusterLockAutoRenew(true)
                .clusterSyncEnabled(false)
                .clusterSyncProvider("NOOP")
                .clusterSyncTopic("")
                .workerMode("AUTO")
                .activeExecutionCount(0)
                .registeredJobCount(0)
                .build();
    }

    private static ZoneId parseZoneIdStrict(String rawZone) {
        try {
            return ZoneId.of(rawZone.trim());
        } catch (DateTimeException ex) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_TRIGGER_INVALID, "非法时区标识: " + rawZone, ex);
        }
    }

    private static ZoneId resolveEngineZoneId(LocalJobRuntimeInfo engineRuntime) {
        if (engineRuntime != null && StringUtils.hasText(engineRuntime.getZone())) {
            try {
                return ZoneId.of(engineRuntime.getZone().trim());
            } catch (DateTimeException ignored) {
                return ZoneId.systemDefault();
            }
        }
        return ZoneId.systemDefault();
    }

    private static String normalizeOptionalZone(String rawZone) {
        String trimmed = ExtJobLocalContextSupport.trimToNull(rawZone);
        return trimmed != null ? parseZoneIdStrict(trimmed).getId() : null;
    }

    private static String resolveZoneUpdate(String requestedZone, String existingZone) {
        if (requestedZone == null) {
            return existingZone;
        }
        return normalizeOptionalZone(requestedZone);
    }

    private static Integer resolveClusterLockAutoRenewUpdate(
            Boolean requestedValue,
            Boolean clearFlag,
            Integer existingValue
    ) {
        if (Boolean.TRUE.equals(clearFlag)) {
            return null;
        }
        if (requestedValue != null) {
            return Boolean.TRUE.equals(requestedValue) ? 1 : 0;
        }
        return existingValue;
    }

    private static String resolveUpdatedCron(ExtJob existing, JobUpdateRequest request, String targetTriggerType) {
        if (request.getCronExpression() != null) {
            return request.getCronExpression();
        }
        if (TriggerType.CRON.name().equalsIgnoreCase(targetTriggerType)
                && TriggerType.CRON.name().equalsIgnoreCase(existing.getTriggerType())) {
            return existing.getCronExpression();
        }
        return null;
    }

    private static Long resolveUpdatedPeriod(
            Long existingValue,
            Long requestedValue,
            String existingTriggerType,
            String targetTriggerType,
            TriggerType expectedType
    ) {
        if (requestedValue != null) {
            return requestedValue;
        }
        if (expectedType.name().equalsIgnoreCase(targetTriggerType)
                && expectedType.name().equalsIgnoreCase(existingTriggerType)) {
            return existingValue;
        }
        return null;
    }

    private static OverlappingStrategy parseStrategyOrDefault(String raw, OverlappingStrategy fallback) {
        String normalized = ExtJobLocalContextSupport.trimUpperToNull(raw);
        if (normalized == null) {
            return fallback;
        }
        try {
            return OverlappingStrategy.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的并发策略: " + raw, ex);
        }
    }

    private static JobTenantMode parseTenantModeOrDefault(String raw, JobTenantMode fallback) {
        String normalized = ExtJobLocalContextSupport.trimUpperToNull(raw);
        if (normalized == null) {
            return fallback;
        }
        try {
            return JobTenantMode.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的多租户模态: " + raw, ex);
        }
    }

    private static JobStatus parseStatusOrDefault(String raw, JobStatus fallback) {
        String normalized = ExtJobLocalContextSupport.trimUpperToNull(raw);
        if (normalized == null) {
            return fallback;
        }
        if (JobStatus.RUNNING.name().equals(normalized)) {
            return JobStatus.RUNNING;
        }
        if (JobStatus.PAUSED.name().equals(normalized)) {
            return JobStatus.PAUSED;
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的任务状态: " + raw);
    }

    private static String normalizeOptionalSource(String raw) {
        String normalized = ExtJobLocalContextSupport.trimUpperToNull(raw);
        if (normalized == null) {
            return null;
        }
        for (JobSourceEnum item : JobSourceEnum.values()) {
            if (item.getCode().equals(normalized)) {
                return item.getCode();
            }
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的任务来源: " + raw);
    }

    private static String normalizeOptionalStatus(String raw) {
        JobStatus status = parseStatusOrDefault(raw, null);
        return status != null ? status.name() : null;
    }

    private static String normalizeOptionalScheduleTriggerType(String raw) {
        String normalized = ExtJobLocalContextSupport.trimUpperToNull(raw);
        if (normalized == null) {
            return null;
        }
        if (TriggerType.CRON.name().equals(normalized)
                || TriggerType.FIXED_RATE.name().equals(normalized)
                || TriggerType.FIXED_DELAY.name().equals(normalized)
                || TriggerType.MANUAL.name().equals(normalized)) {
            return normalized;
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的触发类型筛选: " + raw);
    }

    private record TriggerSpec(TriggerType triggerType, String cronExpression, Long fixedRateMs, Long fixedDelayMs) {
    }
}
