package io.github.atengk.solid.ext.job.local.properties;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 平台轻量定时任务管理扩展（{@code ext-job-local}）强类型配置属性与启动期边界校验。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.job-local")
public class SolidExtJobLocalProperties implements InitializingBean {

    private static final int MIN_RETENTION_DAYS = 1;
    private static final int MAX_RETENTION_DAYS = 3650;
    private static final int MIN_CLEAN_BATCH_SIZE = 100;
    private static final int MAX_CLEAN_BATCH_SIZE = 5000;
    private static final int MIN_CLEAN_MAX_BATCHES = 1;
    private static final int MAX_CLEAN_MAX_BATCHES = 500;
    private static final int MIN_LOG_QUEUE_CAPACITY = 128;
    private static final int MAX_LOG_QUEUE_CAPACITY = 20000;
    private static final int MIN_LOG_FLUSH_BATCH_SIZE = 10;
    private static final int MAX_LOG_FLUSH_BATCH_SIZE = 500;
    private static final int MIN_LOG_TEXT_BYTES = 1024;
    private static final int MAX_LOG_TEXT_BYTES = 1048576;
    private static final int MIN_PARAMS_LENGTH = 256;
    private static final int MAX_PARAMS_LENGTH = 131072;
    private static final int MIN_BATCH_DELETE_SIZE = 1;
    private static final int MAX_BATCH_DELETE_SIZE = 100;

    /**
     * 扩展总开关（默认 false；关闭时前置处理器压低底座调度引擎）
     */
    private boolean enabled = false;

    /**
     * 内置夜间清理任务保留天数（默认 30，允许范围 1~3650）
     */
    private int logRetentionDays = 30;

    /**
     * 单批 ANSI 两步删除主键批大小（默认 1000，允许范围 100~5000）
     */
    private int logCleanBatchSize = 1000;

    /**
     * 单次清理最大批次数上限（默认 50，允许范围 1~500）
     */
    private int logCleanMaxBatchesPerRun = 50;

    /**
     * 异步日志有界队列容量（默认 2048，允许范围 128~20000）
     */
    private int logQueueCapacity = 2048;

    /**
     * 单次异步微批刷库条数（默认 100，允许范围 10~500）
     */
    private int logFlushBatchSize = 100;

    /**
     * 异步微批最大刷盘等待间隔（默认 1s，需大于 0）
     */
    private Duration logFlushInterval = Duration.ofSeconds(1);

    /**
     * {@code error_stack} 与 {@code logs_text} 最大保留字节/字符截断阈值（默认 65536，允许范围 1024~1048576）
     */
    private int logMaxTextBytes = 65536;

    /**
     * {@code defaultParams} 与触发 {@code params} JSON 文本最大长度（默认 16384，允许范围 256~131072）
     */
    private int maxParamsLength = 16384;

    /**
     * 台账单次批量删除上限（默认 50，允许范围 1~100）
     */
    private int batchDeleteMaxSize = 50;

    /**
     * 已废弃：自 {@code 1.1.0}（#270）起手动异步触发已收口至底座 {@code ateng.boot.job.local.worker.*} 线程池，
     * 仅保留配置绑定以向后兼容历史 YAML，不再用于创建独立触发线程池。
     */
    @Deprecated(since = "1.1.0")
    private int triggerPoolCoreSize = 2;

    /**
     * 已废弃：自 {@code 1.1.0}（#270）起手动异步触发已收口至底座 {@code ateng.boot.job.local.worker.*} 线程池，
     * 仅保留配置绑定以向后兼容历史 YAML，不再用于创建独立触发线程池。
     */
    @Deprecated(since = "1.1.0")
    private int triggerPoolMaxSize = 8;

    /**
     * 已废弃：自 {@code 1.1.0}（#270）起手动异步触发已收口至底座 {@code ateng.boot.job.local.worker.*} 线程池，
     * 仅保留配置绑定以向后兼容历史 YAML，不再用于创建独立触发线程池。
     */
    @Deprecated(since = "1.1.0")
    private int triggerQueueCapacity = 64;

    /**
     * 是否注册内置无副作用演示处理器 {@code solidDemoEchoHandler}（默认 false）
     */
    private boolean demoHandlerEnabled = false;

    @Override
    public void afterPropertiesSet() {
        validate();
    }

    /**
     * 校验全部强类型配置项是否落在合法运行区间。
     */
    public void validate() {
        if (logRetentionDays < MIN_RETENTION_DAYS || logRetentionDays > MAX_RETENTION_DAYS) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.log-retention-days 必须介于 1 与 3650 之间: " + logRetentionDays
            );
        }
        if (logCleanBatchSize < MIN_CLEAN_BATCH_SIZE || logCleanBatchSize > MAX_CLEAN_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.log-clean-batch-size 必须介于 100 与 5000 之间: " + logCleanBatchSize
            );
        }
        if (logCleanMaxBatchesPerRun < MIN_CLEAN_MAX_BATCHES || logCleanMaxBatchesPerRun > MAX_CLEAN_MAX_BATCHES) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.log-clean-max-batches-per-run 必须介于 1 与 500 之间: "
                            + logCleanMaxBatchesPerRun
            );
        }
        if (logQueueCapacity < MIN_LOG_QUEUE_CAPACITY || logQueueCapacity > MAX_LOG_QUEUE_CAPACITY) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.log-queue-capacity 必须介于 128 与 20000 之间: " + logQueueCapacity
            );
        }
        if (logFlushBatchSize < MIN_LOG_FLUSH_BATCH_SIZE || logFlushBatchSize > MAX_LOG_FLUSH_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.log-flush-batch-size 必须介于 10 与 500 之间: " + logFlushBatchSize
            );
        }
        if (logFlushInterval == null || logFlushInterval.isZero() || logFlushInterval.isNegative()) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.log-flush-interval 必须大于 0"
            );
        }
        if (logMaxTextBytes < MIN_LOG_TEXT_BYTES || logMaxTextBytes > MAX_LOG_TEXT_BYTES) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.log-max-text-bytes 必须介于 1024 与 1048576 之间: " + logMaxTextBytes
            );
        }
        if (maxParamsLength < MIN_PARAMS_LENGTH || maxParamsLength > MAX_PARAMS_LENGTH) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.max-params-length 必须介于 256 与 131072 之间: " + maxParamsLength
            );
        }
        if (batchDeleteMaxSize < MIN_BATCH_DELETE_SIZE || batchDeleteMaxSize > MAX_BATCH_DELETE_SIZE) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.batch-delete-max-size 必须介于 1 与 100 之间: " + batchDeleteMaxSize
            );
        }
        if (triggerPoolCoreSize < 1 || triggerPoolMaxSize < triggerPoolCoreSize) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local 手动触发线程池核心/最大线程数配置不合法"
            );
        }
        if (triggerQueueCapacity < 1) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.job-local.trigger-queue-capacity 必须大于或等于 1: " + triggerQueueCapacity
            );
        }
    }
}
