package io.github.atengk.solid.ext.taskcenter.engine;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskPreviewError;
import io.github.atengk.solid.common.spi.task.AsyncTaskResultSummary;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskObjectKeySupport;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 异步任务受控执行上下文实现，隔离持久化刷库节流、Redis 热进度写入、
 * 跨实例取消探针与受控本地临时文件承载的产物安全流式上传。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
public class ManagedAsyncTaskContext implements SolidAsyncTaskContext {

    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ExtAsyncTask taskSnapshot;
    private final SolidAsyncTaskHandler handler;
    private final String decryptedParamsJson;
    private final boolean liveSuperAdmin;
    private final ExtAsyncTaskMapper taskMapper;
    private final SolidExtTaskCenterProperties properties;
    private final TaskProgressStore progressStore;
    private final TaskCancelCoordinator cancelCoordinator;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Getter
    private final AtomicBoolean localCancelFlag = new AtomicBoolean(false);
    private final AtomicLong lastCancelProbeMs = new AtomicLong(0L);
    private final ReentrantLock progressFlushLock = new ReentrantLock();

    private final AtomicLong totalCount = new AtomicLong(0L);
    private final AtomicLong processedCount = new AtomicLong(0L);
    private final AtomicLong successCount = new AtomicLong(0L);
    private final AtomicLong failCount = new AtomicLong(0L);
    private volatile int currentProgress = 0;
    private volatile String currentStageMessage = "正在执行任务";
    private volatile int lastFlushedProgress = -1;
    private volatile long lastFlushEpochMs = 0L;

    @Getter
    private volatile AsyncTaskResultSummary resultSummary;
    @Getter
    private volatile String artifactObjectKey;
    @Getter
    private volatile String artifactFilename;
    @Getter
    private volatile String artifactContentType;
    @Getter
    private volatile long artifactFileSize;
    @Getter
    private volatile LocalDateTime artifactExpireTime;

    /**
     * 构造受控任务执行上下文。
     *
     * @param taskSnapshot              任务行快照
     * @param handler                   目标任务处理器
     * @param decryptedParamsJson       解密还原的规范化业务参数 JSON
     * @param liveSuperAdmin            开跑安全复核确认的平台超管实时身份
     * @param taskMapper                任务台账持久层映射
     * @param properties                任务中心配置属性
     * @param progressStore             热进度缓存
     * @param cancelCoordinator         取消协同器
     * @param storageOperationsProvider 存储操作门面提供器
     * @param objectMapper              JSON 序列化器
     * @param clock                     系统时钟
     */
    public ManagedAsyncTaskContext(
            ExtAsyncTask taskSnapshot,
            SolidAsyncTaskHandler handler,
            String decryptedParamsJson,
            boolean liveSuperAdmin,
            ExtAsyncTaskMapper taskMapper,
            SolidExtTaskCenterProperties properties,
            TaskProgressStore progressStore,
            TaskCancelCoordinator cancelCoordinator,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.taskSnapshot = taskSnapshot;
        this.handler = handler;
        this.decryptedParamsJson = decryptedParamsJson;
        this.liveSuperAdmin = liveSuperAdmin;
        this.taskMapper = taskMapper;
        this.properties = properties;
        this.progressStore = progressStore;
        this.cancelCoordinator = cancelCoordinator;
        this.storageOperationsProvider = storageOperationsProvider;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.totalCount.set(taskSnapshot.getTotalCount() != null ? taskSnapshot.getTotalCount() : 0L);
    }

    @Override
    public Long getTaskId() {
        return taskSnapshot.getId();
    }

    @Override
    public Long getTenantId() {
        return taskSnapshot.getTenantId();
    }

    @Override
    public Long getOperatorUserId() {
        return taskSnapshot.getOperatorUserId();
    }

    @Override
    public String getOperatorUsername() {
        return taskSnapshot.getOperatorUsername();
    }

    @Override
    public Long getOperatorOwnerTenantId() {
        return taskSnapshot.getOperatorOwnerTenantId();
    }

    @Override
    public boolean isOperatorSuperAdmin() {
        return liveSuperAdmin;
    }

    @Override
    public String getTaskCode() {
        return taskSnapshot.getTaskCode();
    }

    @Override
    public String getParamsJson() {
        return decryptedParamsJson;
    }

    @Override
    public String getSourceObjectKey() {
        return taskSnapshot.getSourceObjectKey();
    }

    @Override
    public String getSourceFilename() {
        return taskSnapshot.getSourceFilename();
    }

    @Override
    public long getSourceFileSize() {
        return taskSnapshot.getSourceFileSize() != null ? taskSnapshot.getSourceFileSize() : 0L;
    }

    @Override
    public boolean isCancelled() {
        return cancelCoordinator.isCancelledThrottled(taskSnapshot.getId(), localCancelFlag, lastCancelProbeMs);
    }

    @Override
    public void throwIfCancelled() {
        if (isCancelled()) {
            throw new TaskCancelledException();
        }
    }

    @Override
    public void reportTotal(long totalCount) {
        long safeTotal = Math.max(0L, totalCount);
        this.totalCount.set(safeTotal);
        long processed = this.processedCount.get();
        int pct = TaskProgressSnapshot.computeProgress(processed, safeTotal);
        this.currentProgress = pct;
        TaskProgressSnapshot snapshot = new TaskProgressSnapshot(
                safeTotal,
                processed,
                this.successCount.get(),
                this.failCount.get(),
                pct,
                this.currentStageMessage
        );
        progressStore.save(taskSnapshot.getId(), snapshot);
        TenantContextHolder.runWithoutTenant(() -> taskMapper.update(
                null,
                Wrappers.<ExtAsyncTask>lambdaUpdate()
                        .eq(ExtAsyncTask::getId, taskSnapshot.getId())
                        .eq(ExtAsyncTask::getStatus, "RUNNING")
                        .set(ExtAsyncTask::getTotalCount, safeTotal)
                        .set(ExtAsyncTask::getProgress, pct)
                        .set(ExtAsyncTask::getUpdateTime, LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE)))
        ));
    }

    @Override
    public void reportProgress(long processedCount, long successCount, long failCount, String stageMessage) {
        long safeProcessed = Math.max(0L, processedCount);
        long safeSuccess = Math.max(0L, successCount);
        long safeFail = Math.max(0L, failCount);
        long total = this.totalCount.get();
        int pct = TaskProgressSnapshot.computeProgress(safeProcessed, total);
        String cleanStage = StringUtils.hasText(stageMessage)
                ? TaskContextSupport.truncateSingleLine(stageMessage, 255)
                : this.currentStageMessage;

        this.processedCount.set(safeProcessed);
        this.successCount.set(safeSuccess);
        this.failCount.set(safeFail);
        this.currentProgress = pct;
        this.currentStageMessage = cleanStage;

        progressStore.save(taskSnapshot.getId(), new TaskProgressSnapshot(
                total, safeProcessed, safeSuccess, safeFail, pct, cleanStage
        ));

        progressFlushLock.lock();
        try {
            long nowMs = clock.millis();
            boolean percentReached = this.lastFlushedProgress < 0
                    || Math.abs(pct - this.lastFlushedProgress) >= properties.getProgressFlushPercentStep();
            boolean intervalReached = nowMs - this.lastFlushEpochMs >= properties.getProgressFlushInterval().toMillis();
            if (!percentReached && !intervalReached) {
                return;
            }
            this.lastFlushedProgress = pct;
            this.lastFlushEpochMs = nowMs;
        } finally {
            progressFlushLock.unlock();
        }

        flushProgressToDb(total, safeProcessed, safeSuccess, safeFail, pct, cleanStage);
    }

    @Override
    public InputStream openSourceStream() throws IOException {
        String sourceKey = taskSnapshot.getSourceObjectKey();
        if (!StringUtils.hasText(sourceKey)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "当前任务未关联导入源文件");
        }
        StorageOperations storage = requireStorageOperations();
        try {
            return storage.download(sourceKey);
        } catch (StorageException ex) {
            throw new IOException("读取任务导入源文件流失败: " + ex.getMsg(), ex);
        }
    }

    @Override
    public void writeArtifact(String filename, String contentType, ArtifactWriter writer) throws Exception {
        if (writer == null) {
            throw new IllegalArgumentException("产物写出回调 writer 不能为空");
        }
        // 仅允许 PARTIAL_COMMIT 导入任务在取消前已收集失败行时封存《纠错清单.xlsx》，导出与只读任务取消后严禁上传
        boolean allowPostCancelImportSeal = handler.getTaskType() == AsyncTaskType.IMPORT
                && handler.getCommitMode() == AsyncTaskCommitMode.PARTIAL_COMMIT;
        if (!allowPostCancelImportSeal) {
            throwIfCancelled();
        }

        String safeFilename = TaskContextSupport.sanitizeDownloadFilename(filename, "xlsx");
        String safeExt = TaskObjectKeySupport.resolveSafeArtifactExtension(safeFilename);
        String safeContentType = resolveSafeArtifactContentType(contentType, safeExt);
        Path tempFile = Files.createTempFile("solid-task-" + taskSnapshot.getId() + "-", "." + safeExt);
        try {
            // 1. 先落受控本地临时文件并完整关闭缓冲输出流，确保得到精确落盘字节长度
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tempFile))) {
                writer.write(out);
            }
            if (!allowPostCancelImportSeal) {
                throwIfCancelled();
            }

            long exactSize = Files.size(tempFile);
            LocalDate today = LocalDate.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
            String objectKey = TaskObjectKeySupport.generateArtifactObjectKey(
                    taskSnapshot.getTenantId(),
                    taskSnapshot.getId(),
                    safeExt,
                    today
            );

            StorageOperations storage = requireStorageOperations();
            // 若部分提交导入是在中断退出路径封存纠错清单，上传存储阶段暂时复位线程中断标志防 ClosedByInterruptException
            boolean clearedInterrupt = allowPostCancelImportSeal && Thread.interrupted();
            try (InputStream in = Files.newInputStream(tempFile)) {
                storage.upload(StorageUploadRequest.builder()
                        .path(objectKey)
                        .inputStream(in)
                        .contentType(safeContentType)
                        .size(exactSize)
                        .publicRead(false)
                        .overwrite(true)
                        .build());
            } finally {
                if (clearedInterrupt) {
                    Thread.currentThread().interrupt();
                }
            }

            this.artifactObjectKey = objectKey;
            this.artifactFilename = safeFilename;
            this.artifactContentType = safeContentType;
            this.artifactFileSize = exactSize;
            this.artifactExpireTime = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE))
                    .plusDays(Math.max(1, properties.getArtifactRetentionDays()));
        } finally {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException ex) {
                log.warn("删除任务产物本地临时文件失败: tempFile={}", tempFile, ex);
            }
        }
    }

    @Override
    public void setResultSummary(AsyncTaskResultSummary summary) {
        if (summary == null) {
            this.resultSummary = null;
            return;
        }
        int limit = Math.max(1, properties.getPreviewErrorLimit());
        List<AsyncTaskPreviewError> errors = summary.previewErrors();
        if (errors.size() > limit || !summary.previewTruncated() && summary.failCount() > errors.size()) {
            List<AsyncTaskPreviewError> capped = errors.size() > limit ? errors.subList(0, limit) : errors;
            boolean truncated = summary.previewTruncated() || summary.failCount() > capped.size() || errors.size() > limit;
            this.resultSummary = new AsyncTaskResultSummary(
                    summary.totalCount(),
                    summary.processedCount(),
                    summary.successCount(),
                    summary.failCount(),
                    truncated,
                    capped,
                    summary.extra()
            );
        } else {
            this.resultSummary = summary;
        }
        if (summary.totalCount() > 0L && this.totalCount.get() <= 0L) {
            this.totalCount.set(summary.totalCount());
        }
        this.processedCount.set(Math.max(0L, summary.processedCount()));
        this.successCount.set(Math.max(0L, summary.successCount()));
        this.failCount.set(Math.max(0L, summary.failCount()));
    }

    long getRecordedTotalCount() {
        return totalCount.get();
    }

    long getRecordedProcessedCount() {
        return processedCount.get();
    }

    long getRecordedSuccessCount() {
        return successCount.get();
    }

    long getRecordedFailCount() {
        return failCount.get();
    }

    int getRecordedProgress() {
        return currentProgress;
    }

    String getRecordedStageMessage() {
        return currentStageMessage;
    }

    String serializeResultSummaryJson() {
        if (resultSummary == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(resultSummary);
        } catch (JsonProcessingException ex) {
            log.warn("序列化任务结果摘要失败: taskId={}", taskSnapshot.getId(), ex);
            return null;
        }
    }

    private void flushProgressToDb(
            long total,
            long processed,
            long success,
            long fail,
            int pct,
            String cleanStage
    ) {
        TenantContextHolder.runWithoutTenant(() -> taskMapper.update(
                null,
                Wrappers.<ExtAsyncTask>lambdaUpdate()
                        .eq(ExtAsyncTask::getId, taskSnapshot.getId())
                        .eq(ExtAsyncTask::getStatus, "RUNNING")
                        .set(ExtAsyncTask::getTotalCount, total)
                        .set(ExtAsyncTask::getProcessedCount, processed)
                        .set(ExtAsyncTask::getSuccessCount, success)
                        .set(ExtAsyncTask::getFailCount, fail)
                        .set(ExtAsyncTask::getProgress, pct)
                        .set(ExtAsyncTask::getStageMessage, cleanStage)
                        .set(ExtAsyncTask::getUpdateTime, LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE)))
        ));
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_ARTIFACT_NOT_READY, "对象存储服务未启用");
        }
        return storage;
    }

    private static String resolveSafeArtifactContentType(String contentType, String safeExt) {
        if (StringUtils.hasText(contentType)) {
            String trimmed = contentType.trim();
            if (trimmed.indexOf('\r') < 0 && trimmed.indexOf('\n') < 0 && trimmed.length() <= 128) {
                return trimmed;
            }
        }
        return "xlsx".equalsIgnoreCase(safeExt) ? XLSX_CONTENT_TYPE : "application/octet-stream";
    }
}
