package io.github.atengk.solid.ext.job.local.storage;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.job.local.enums.TriggerType;
import io.github.atengk.boot.job.local.lifecycle.LocalJobLifecycleManager;
import io.github.atengk.boot.job.local.model.JobExecutionRecord;
import io.github.atengk.boot.job.local.storage.JobLogStorageProvider;
import io.github.atengk.boot.mybatisplus.util.BatchUtil;
import io.github.atengk.solid.ext.job.local.entity.ExtJobLog;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobLogMapper;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import io.github.atengk.solid.ext.job.local.properties.SolidExtJobLocalProperties;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalContextSupport;
import io.github.atengk.solid.ext.job.local.vo.JobLogCleanResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 定时任务有界异步微批日志存储与集群单调快照更新组件。
 * <p>
 * 1. {@link #saveLog(JobExecutionRecord)} 仅执行非阻塞有界入队，满队直接丢弃新记录、累加丢弃计数并按最小 10 秒间隔降频告警，
 * 绝不阻塞定时任务 Worker 线程；<br>
 * 2. 后台守护刷盘线程按微批阈值或最大等待间隔批量插入 {@code ext_job_log}，随后按 {@code job_name} 归并本批最新触发时间，
 * 条件单调回写 {@code ext_job.last_*} 快照列（不修改 {@code update_by}/{@code update_time}）；<br>
 * 3. {@link SmartLifecycle#getPhase()} 设为 {@code LocalJobLifecycleManager.LIFECYCLE_PHASE - 20}，确保早于任务启动、晚于底座停机排空后再刷尽尾批日志。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
public class DbJobLogStorageProvider implements JobLogStorageProvider, SmartLifecycle {

    /**
     * 三段启停相序中的日志异步刷盘生命周期阶段值（早于动态任务加载与底座调度启动，晚于底座停机排空关闭）
     */
    public static final int LIFECYCLE_PHASE = LocalJobLifecycleManager.LIFECYCLE_PHASE - 20;

    private static final int MAX_SUMMARY_CHARS = 1000;
    private static final int MAX_SNAPSHOT_RESULT_CHARS = 500;
    private static final int DEFAULT_LIST_LIMIT = 100;
    private static final int MAX_LIST_LIMIT = 500;
    private static final long DROP_WARN_INTERVAL_MS = 10_000L;
    private static final String TRUNCATED_SUFFIX = "...[TRUNCATED]";

    private final ExtJobLogMapper extJobLogMapper;
    private final ExtJobMapper extJobMapper;
    private final ExtJobLogCleanupService cleanupService;
    private final SolidExtJobLocalProperties properties;
    private final ArrayBlockingQueue<ExtJobLog> queue;
    private final int queueCapacity;

    private final AtomicLong droppedCount = new AtomicLong(0L);
    private final AtomicLong lastWarnEpochMs = new AtomicLong(0L);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ReentrantLock wakeLock = new ReentrantLock();
    private final Condition wakeCondition = wakeLock.newCondition();

    private volatile Thread flushThread;

    public DbJobLogStorageProvider(
            ExtJobLogMapper extJobLogMapper,
            ExtJobMapper extJobMapper,
            ExtJobLogCleanupService cleanupService,
            SolidExtJobLocalProperties properties
    ) {
        this.extJobLogMapper = extJobLogMapper;
        this.extJobMapper = extJobMapper;
        this.cleanupService = cleanupService;
        this.properties = properties;
        this.queueCapacity = Math.max(1, properties.getLogQueueCapacity());
        this.queue = new ArrayBlockingQueue<>(this.queueCapacity);
    }

    @Override
    public int getPhase() {
        return LIFECYCLE_PHASE;
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread worker = new Thread(this::runFlushLoop, "ext-job-local-log-writer");
        worker.setDaemon(true);
        this.flushThread = worker;
        worker.start();
        log.info("启动定时任务异步微批日志刷盘线程 [phase={}, queueCapacity={}, flushBatchSize={}]",
                getPhase(), queueCapacity, properties.getLogFlushBatchSize());
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        signalWorker();
        Thread worker = this.flushThread;
        if (worker != null && worker != Thread.currentThread()) {
            try {
                worker.join(10_000L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        this.flushThread = null;
        flushPending();
        log.info("定时任务异步微批日志刷盘组件已完成停机尾批排空");
    }

    @Override
    public void stop(Runnable callback) {
        try {
            stop();
        } finally {
            if (callback != null) {
                callback.run();
            }
        }
    }

    @Override
    public void saveLog(JobExecutionRecord record) {
        if (record == null || !StringUtils.hasText(record.getJobName())) {
            return;
        }
        ExtJobLog entity = toEntity(record);
        if (!queue.offer(entity)) {
            long totalDropped = droppedCount.incrementAndGet();
            logDropWarningRateLimited(totalDropped);
            return;
        }
        if (queue.size() >= Math.max(1, properties.getLogFlushBatchSize())) {
            signalWorker();
        }
    }

    @Override
    public List<JobExecutionRecord> listLogs(String jobName, int limit) {
        int effectiveLimit = limit <= 0 ? DEFAULT_LIST_LIMIT : Math.min(limit, MAX_LIST_LIMIT);
        return TenantContextHolder.runWithoutTenant(() -> {
            Page<ExtJobLog> page = extJobLogMapper.selectPage(
                    new Page<>(1, effectiveLimit, false),
                    Wrappers.<ExtJobLog>lambdaQuery()
                            .eq(StringUtils.hasText(jobName), ExtJobLog::getJobName,
                                    StringUtils.hasText(jobName) ? jobName.trim() : null)
                            .orderByDesc(ExtJobLog::getFireTime)
                            .orderByDesc(ExtJobLog::getId)
            );
            List<ExtJobLog> records = page != null ? page.getRecords() : null;
            if (records == null || records.isEmpty()) {
                return Collections.emptyList();
            }
            return records.stream().map(DbJobLogStorageProvider::toRecord).toList();
        });
    }

    @Override
    public int cleanExpiredLogs(Instant expireBefore) {
        if (expireBefore == null || cleanupService == null) {
            return 0;
        }
        JobLogCleanResultVO result = cleanupService.cleanExpiredLogsBefore(
                ExtJobLocalContextSupport.toLocalDateTime(expireBefore)
        );
        return (int) Math.min(Integer.MAX_VALUE, result.getDeletedCount());
    }

    /**
     * 同步将当前异步缓冲队列中的待写入日志全部刷入数据库并单调回写任务最近执行快照（停机排空与单测共用）。
     *
     * @return 本次实际刷库条数
     */
    public int flushPending() {
        int batchSize = Math.max(1, properties.getLogFlushBatchSize());
        int totalFlushed = 0;
        while (!queue.isEmpty()) {
            List<ExtJobLog> batch = new ArrayList<>(batchSize);
            int drained = queue.drainTo(batch, batchSize);
            if (drained <= 0) {
                break;
            }
            flushBatchSafely(batch);
            totalFlushed += drained;
        }
        return totalFlushed;
    }

    /**
     * 获取当前异步日志队列中待刷盘记录数。
     *
     * @return 当前排队条数
     */
    public int getQueueSize() {
        return queue.size();
    }

    /**
     * 获取异步日志有界队列最大容量。
     *
     * @return 队列容量上限
     */
    public int getQueueCapacity() {
        return queueCapacity;
    }

    /**
     * 获取自启动以来因日志缓冲队满被丢弃的日志累计条数。
     *
     * @return 累计丢弃条数
     */
    public long getDroppedCount() {
        return droppedCount.get();
    }

    private void runFlushLoop() {
        long intervalMs = Math.max(50L, properties.getLogFlushInterval().toMillis());
        while (running.get() || !queue.isEmpty()) {
            try {
                if (queue.isEmpty()) {
                    awaitFlushInterval(intervalMs);
                    if (!running.get() && queue.isEmpty()) {
                        break;
                    }
                }
                int batchSize = Math.max(1, properties.getLogFlushBatchSize());
                List<ExtJobLog> batch = new ArrayList<>(batchSize);
                if (queue.drainTo(batch, batchSize) > 0) {
                    flushBatchSafely(batch);
                }
            } catch (Throwable ex) {
                log.error("定时任务异步日志刷盘循环发生未预期异常: {}", ex.getMessage(), ex);
            }
        }
    }

    private void awaitFlushInterval(long intervalMs) {
        wakeLock.lock();
        try {
            if (running.get() && queue.isEmpty()) {
                wakeCondition.await(intervalMs, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            wakeLock.unlock();
        }
    }

    private void signalWorker() {
        wakeLock.lock();
        try {
            wakeCondition.signalAll();
        } finally {
            wakeLock.unlock();
        }
    }

    private void flushBatchSafely(List<ExtJobLog> batch) {
        try {
            TenantContextHolder.runWithoutTenant(() -> {
                BatchUtil.insertBatch(extJobLogMapper, batch);
                Map<String, ExtJobLog> latestByJob = mergeLatestSnapshotPerJob(batch);
                for (ExtJobLog latest : latestByJob.values()) {
                    String snapshotMsg = truncateChars(latest.getResultMsg(), MAX_SNAPSHOT_RESULT_CHARS);
                    extJobMapper.updateLastExecutionSnapshot(
                            latest.getJobName(),
                            latest.getFireTime(),
                            latest.getFinishTime(),
                            latest.getDurationMs(),
                            latest.getStatus(),
                            latest.getTraceId(),
                            snapshotMsg
                    );
                }
            });
        } catch (Throwable ex) {
            log.error("定时任务执行日志批量落盘或快照更新失败 [batchSize={}]: {}", batch.size(), ex.getMessage(), ex);
        }
    }

    private static Map<String, ExtJobLog> mergeLatestSnapshotPerJob(List<ExtJobLog> batch) {
        Map<String, ExtJobLog> latestMap = new LinkedHashMap<>(batch.size());
        for (ExtJobLog item : batch) {
            if (item == null || !StringUtils.hasText(item.getJobName()) || item.getFireTime() == null) {
                continue;
            }
            latestMap.merge(item.getJobName(), item, (existing, candidate) ->
                    candidate.getFireTime().isBefore(existing.getFireTime()) ? existing : candidate
            );
        }
        return latestMap;
    }

    private ExtJobLog toEntity(JobExecutionRecord record) {
        int maxTextBytes = Math.max(128, properties.getLogMaxTextBytes());
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime fireTime = ExtJobLocalContextSupport.toLocalDateTime(record.getFireTime());

        ExtJobLog entity = new ExtJobLog();
        entity.setId(IdWorker.getId());
        entity.setJobName(truncateChars(record.getJobName().trim(), 120));
        entity.setTraceId(StringUtils.hasText(record.getTraceId())
                ? truncateChars(record.getTraceId().trim(), 64)
                : "");
        entity.setNodeId(StringUtils.hasText(record.getNodeId())
                ? truncateChars(record.getNodeId().trim(), 128)
                : null);
        entity.setExecutionTenantId(StringUtils.hasText(record.getTenantId())
                ? truncateChars(record.getTenantId().trim(), 64)
                : null);
        entity.setTriggerType(record.getTriggerType() != null
                ? record.getTriggerType().name()
                : TriggerType.CRON.name());
        entity.setFireTime(fireTime != null ? fireTime : now);
        entity.setFinishTime(ExtJobLocalContextSupport.toLocalDateTime(record.getFinishTime()));
        entity.setDurationMs(record.getDurationMs());
        entity.setStatus(StringUtils.hasText(record.getStatus()) ? record.getStatus().trim() : "SUCCESS");
        entity.setRetryCount(Math.max(0, record.getRetryCount()));
        entity.setResultMsg(truncateChars(record.getResultMsg(), MAX_SUMMARY_CHARS));
        entity.setErrorMessage(truncateChars(record.getErrorMessage(), MAX_SUMMARY_CHARS));
        entity.setErrorStack(truncateUtf8BytesAndChars(record.getErrorStack(), maxTextBytes));
        entity.setLogsText(joinAndTruncateLogs(record.getLogs(), maxTextBytes));
        entity.setCreateTime(now);
        return entity;
    }

    private static JobExecutionRecord toRecord(ExtJobLog entity) {
        TriggerType triggerType = TriggerType.CRON;
        if (StringUtils.hasText(entity.getTriggerType())) {
            try {
                triggerType = TriggerType.valueOf(entity.getTriggerType().trim());
            } catch (IllegalArgumentException ignored) {
                triggerType = TriggerType.MANUAL;
            }
        }
        List<String> logs = Collections.emptyList();
        if (StringUtils.hasText(entity.getLogsText())) {
            logs = Arrays.asList(entity.getLogsText().split("\\r?\\n"));
        }
        return JobExecutionRecord.builder()
                .id(entity.getId() != null ? String.valueOf(entity.getId()) : null)
                .jobName(entity.getJobName())
                .traceId(entity.getTraceId())
                .nodeId(entity.getNodeId())
                .tenantId(entity.getExecutionTenantId())
                .triggerType(triggerType)
                .fireTime(ExtJobLocalContextSupport.toInstant(entity.getFireTime()))
                .finishTime(ExtJobLocalContextSupport.toInstant(entity.getFinishTime()))
                .durationMs(entity.getDurationMs())
                .status(entity.getStatus())
                .resultMsg(entity.getResultMsg())
                .errorMessage(entity.getErrorMessage())
                .errorStack(entity.getErrorStack())
                .retryCount(entity.getRetryCount() != null ? entity.getRetryCount() : 0)
                .logs(logs)
                .build();
    }

    private void logDropWarningRateLimited(long totalDropped) {
        long nowMs = System.currentTimeMillis();
        long prevMs = lastWarnEpochMs.get();
        if (nowMs - prevMs >= DROP_WARN_INTERVAL_MS && lastWarnEpochMs.compareAndSet(prevMs, nowMs)) {
            log.warn("定时任务异步执行日志缓冲队列已满（capacity={}），已丢弃新日志记录以免阻塞调度线程，累计丢弃条数={}",
                    queueCapacity, totalDropped);
        }
    }

    private static String joinAndTruncateLogs(List<String> logs, int maxBytes) {
        if (logs == null || logs.isEmpty()) {
            return null;
        }
        String joined = String.join("\n", logs);
        return truncateUtf8BytesAndChars(joined, maxBytes);
    }

    static String truncateChars(String text, int maxChars) {
        if (text == null || maxChars <= 0) {
            return null;
        }
        if (text.length() <= maxChars) {
            return text;
        }
        if (maxChars <= TRUNCATED_SUFFIX.length()) {
            return text.substring(0, maxChars);
        }
        return text.substring(0, maxChars - TRUNCATED_SUFFIX.length()) + TRUNCATED_SUFFIX;
    }

    static String truncateUtf8BytesAndChars(String text, int maxBytesAndChars) {
        if (text == null || maxBytesAndChars <= 0) {
            return null;
        }
        byte[] rawBytes = text.getBytes(StandardCharsets.UTF_8);
        if (text.length() <= maxBytesAndChars && rawBytes.length <= maxBytesAndChars) {
            return text;
        }
        int budget = maxBytesAndChars - TRUNCATED_SUFFIX.getBytes(StandardCharsets.UTF_8).length;
        if (budget <= 0) {
            return truncateChars(text, maxBytesAndChars);
        }
        StringBuilder sb = new StringBuilder(Math.min(text.length(), maxBytesAndChars));
        int usedBytes = 0;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            int charCount = Character.charCount(codePoint);
            String symbol = text.substring(i, i + charCount);
            int symbolBytes = symbol.getBytes(StandardCharsets.UTF_8).length;
            if (sb.length() + charCount > budget || usedBytes + symbolBytes > budget) {
                break;
            }
            sb.append(symbol);
            usedBytes += symbolBytes;
            i += charCount;
        }
        sb.append(TRUNCATED_SUFFIX);
        return sb.toString();
    }
}
