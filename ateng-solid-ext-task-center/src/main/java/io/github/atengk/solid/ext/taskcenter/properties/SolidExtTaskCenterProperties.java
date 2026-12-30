package io.github.atengk.solid.ext.taskcenter.properties;

import io.github.atengk.solid.ext.taskcenter.enums.TaskUploadMode;
import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

/**
 * 异步任务中心（{@code ext-task-center}）强类型配置属性与启动期边界校验。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.task-center")
public class SolidExtTaskCenterProperties implements InitializingBean {

    private static final DataSize MIN_MAX_FILE_SIZE = DataSize.ofMegabytes(1);
    private static final DataSize MAX_MAX_FILE_SIZE = DataSize.ofMegabytes(200);
    private static final DataSize MIN_PART_SIZE = DataSize.ofMegabytes(5);
    private static final DataSize MAX_SERVER_PROXY_PART_SIZE = DataSize.ofMegabytes(8);

    /**
     * 扩展总开关（默认 false，对应 SOLID_EXT_TASK_CENTER_ENABLED）
     */
    private boolean enabled = false;

    /**
     * 异步任务进入非取消终态（SUCCESS / PARTIAL_SUCCESS / FAILED）后是否自动桥接发送站内信通知（默认 true）
     */
    private boolean notifyEnabled = true;

    /**
     * 上传模式裁决策略（默认 AUTO，可选 SERVER_PROXY）
     */
    private TaskUploadMode uploadMode = TaskUploadMode.AUTO;

    /**
     * 异步导入源文件物理体积上限（默认 50MB，范围 [1MB, 200MB]）
     */
    private DataSize maxFileSize = DataSize.ofMegabytes(50);

    /**
     * S3 单直传与分片直传切换阈值（默认 20MB）
     */
    private DataSize presignedSingleThreshold = DataSize.ofMegabytes(20);

    /**
     * 分片大小（默认 5MB；S3 下限 5MB，SERVER_PROXY 模式上限 8MB）
     */
    private DataSize partSize = DataSize.ofMegabytes(5);

    /**
     * 上传会话有效时长（默认 2h）
     */
    private Duration uploadSessionTtl = Duration.ofHours(2);

    /**
     * 预签名上传 URL 有效时长（默认 1h，不得超过 uploadSessionTtl）
     */
    private Duration presignedUploadTtl = Duration.ofHours(1);

    /**
     * 产物下载短链有效期（默认 5m，强制现签 attachment）
     */
    private Duration downloadUrlTtl = Duration.ofMinutes(5);

    /**
     * 单用户同工作租户下活跃（PENDING + RUNNING）任务并发上限（默认 3）
     */
    private int maxConcurrentPerUser = 3;

    /**
     * 单租户下活跃任务总并发上限（默认 10）
     */
    private int maxConcurrentPerTenant = 10;

    /**
     * 单服务实例受管执行池最大并发任务信号量（默认 4）
     */
    private int maxNodeConcurrency = 4;

    /**
     * 单任务最大处理行数默认上限（默认 100000）
     */
    private int maxRowsPerTask = 100_000;

    /**
     * 流式导入分批大小（默认 500）
     */
    private int importBatchSize = 500;

    /**
     * JSON 摘要截断预览错误条数上限（默认 200）
     */
    private int previewErrorLimit = 200;

    /**
     * 进度写库百分比步长阈值（默认 5）
     */
    private int progressFlushPercentStep = 5;

    /**
     * 进度写库最小时间间隔（默认 2s）
     */
    private Duration progressFlushInterval = Duration.ofSeconds(2);

    /**
     * RUNNING 任务分布式租约时长（默认 5m）
     */
    private Duration leaseDuration = Duration.ofMinutes(5);

    /**
     * 运行中租约续期心跳间隔（默认 60s）
     */
    private Duration heartbeatInterval = Duration.ofSeconds(60);

    /**
     * 孤儿任务扫描收敛周期（默认 2m）
     */
    private Duration orphanScanInterval = Duration.ofMinutes(2);

    /**
     * PENDING 排队滞留孤儿收敛超时阈值（默认 15m）
     */
    private Duration pendingTimeout = Duration.ofMinutes(15);

    /**
     * 优雅停机等待在跑任务中断退出的宽限时间（默认 15s）
     */
    private Duration shutdownGracePeriod = Duration.ofSeconds(15);

    /**
     * 未消费弃传导入源文件兜底清理时长（默认 24h）
     */
    private Duration sourceOrphanTtl = Duration.ofHours(24);

    /**
     * 导出/纠错产物保留天数（默认 7）
     */
    private int artifactRetentionDays = 7;

    /**
     * 任务台账物理保留天数（默认 30）
     */
    private int taskRetentionDays = 30;

    /**
     * 低峰清理调度 Cron 表达式（默认每日 03:45）
     */
    private String cleanupCron = "0 45 3 * * ?";

    @Override
    public void afterPropertiesSet() {
        validateUploadConfig();
        validateConcurrencyAndExecutionConfig();
        validateRetentionAndCleanupConfig();
    }

    /**
     * 返回服务端代理模式下单分片实际采用的字节上限（硬上限 8MB）。
     *
     * @return 代理分片字节大小
     */
    public long resolveEffectiveProxyPartSizeBytes() {
        long configured = partSize != null ? partSize.toBytes() : MIN_PART_SIZE.toBytes();
        return Math.min(configured, MAX_SERVER_PROXY_PART_SIZE.toBytes());
    }

    private void validateUploadConfig() {
        if (uploadMode == null) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.upload-mode 不能为空");
        }
        if (maxFileSize == null
                || maxFileSize.toBytes() < MIN_MAX_FILE_SIZE.toBytes()
                || maxFileSize.toBytes() > MAX_MAX_FILE_SIZE.toBytes()) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.max-file-size 必须位于 [1MB, 200MB] 范围内");
        }
        if (presignedSingleThreshold == null || presignedSingleThreshold.toBytes() <= 0) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.presigned-single-threshold 必须大于 0");
        }
        if (partSize == null || partSize.toBytes() < MIN_PART_SIZE.toBytes()) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.part-size 不能小于 5MB");
        }
        if (uploadMode == TaskUploadMode.SERVER_PROXY
                && partSize.toBytes() > MAX_SERVER_PROXY_PART_SIZE.toBytes()) {
            throw new IllegalArgumentException("SERVER_PROXY 模式下 ateng.solid.ext.task-center.part-size 不能超过 8MB");
        }
        requirePositiveDuration(uploadSessionTtl, "upload-session-ttl");
        requirePositiveDuration(presignedUploadTtl, "presigned-upload-ttl");
        if (presignedUploadTtl.compareTo(uploadSessionTtl) > 0) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.presigned-upload-ttl 不得超过 upload-session-ttl");
        }
        requirePositiveDuration(downloadUrlTtl, "download-url-ttl");
    }

    private void validateConcurrencyAndExecutionConfig() {
        if (maxConcurrentPerUser < 1) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.max-concurrent-per-user 必须 >= 1");
        }
        if (maxConcurrentPerTenant < maxConcurrentPerUser) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.task-center.max-concurrent-per-tenant 不能小于 max-concurrent-per-user");
        }
        if (maxNodeConcurrency < 1) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.max-node-concurrency 必须 >= 1");
        }
        if (maxRowsPerTask < 1) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.max-rows-per-task 必须 >= 1");
        }
        if (importBatchSize < 1) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.import-batch-size 必须 >= 1");
        }
        if (previewErrorLimit < 1) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.preview-error-limit 必须 >= 1");
        }
        if (progressFlushPercentStep < 1 || progressFlushPercentStep > 100) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.progress-flush-percent-step 必须位于 [1, 100]");
        }
        requirePositiveDuration(progressFlushInterval, "progress-flush-interval");
        requirePositiveDuration(leaseDuration, "lease-duration");
        requirePositiveDuration(heartbeatInterval, "heartbeat-interval");
        if (heartbeatInterval.compareTo(leaseDuration) >= 0) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.heartbeat-interval 必须严格小于 lease-duration");
        }
        requirePositiveDuration(orphanScanInterval, "orphan-scan-interval");
        requirePositiveDuration(pendingTimeout, "pending-timeout");
        requirePositiveDuration(shutdownGracePeriod, "shutdown-grace-period");
    }

    private void validateRetentionAndCleanupConfig() {
        requirePositiveDuration(sourceOrphanTtl, "source-orphan-ttl");
        if (artifactRetentionDays < 1) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.artifact-retention-days 必须 >= 1");
        }
        if (taskRetentionDays < 1) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.task-retention-days 必须 >= 1");
        }
        if (taskRetentionDays < artifactRetentionDays) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.task-center.task-retention-days 必须 >= artifact-retention-days（任务台账保留天数不能小于产物保留天数）");
        }
        if (!StringUtils.hasText(cleanupCron) || !CronExpression.isValidExpression(cleanupCron.trim())) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center.cleanup-cron 必须为合法 Cron 表达式");
        }
        this.cleanupCron = cleanupCron.trim();
    }

    private static void requirePositiveDuration(Duration value, String key) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("ateng.solid.ext.task-center." + key + " 必须为正时长");
        }
    }
}
