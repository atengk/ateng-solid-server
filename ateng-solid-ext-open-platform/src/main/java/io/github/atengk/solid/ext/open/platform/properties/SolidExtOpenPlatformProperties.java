package io.github.atengk.solid.ext.open.platform.properties;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * 开放平台与出站 Webhook 扩展（{@code ext-open-platform}）强类型配置属性与启动期边界校验。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.open-platform")
public class SolidExtOpenPlatformProperties implements InitializingBean {

    private static final long MIN_TIMESTAMP_TOLERANCE_SECONDS = 30L;
    private static final long MAX_TIMESTAMP_TOLERANCE_SECONDS = 900L;

    /**
     * 是否启用开放平台扩展（默认 false）
     */
    private boolean enabled = false;

    /**
     * 入站 {@code X-Timestamp} 允许时钟漂移与防重放时间窗（秒，范围 {@code 30 ~ 900}，默认 300）
     */
    private long timestampToleranceSeconds = 300L;

    /**
     * 入站 {@code /open/**} 计算 BodySha256 的有界请求体缓存上限（默认 1MB，超限直返 400）
     */
    private DataSize maxBodySize = DataSize.ofMegabytes(1);

    /**
     * 应用未单独配置限流配额时的默认每分钟请求上限（默认 600）
     */
    private int defaultRateLimitPerMinute = 600;

    /**
     * 本地热点应用与订阅缓存 TTL（秒，默认 60；集群变更走 Redis Pub/Sub 即时驱逐）
     */
    private long cacheTtlSeconds = 60L;

    /**
     * 是否将未知 {@code AppKey} 请求写入 {@code ext_open_call_log}（默认 false 防扫描打爆库）
     */
    private boolean logUnknownApp = false;

    /**
     * 双日志表自动清理留存天数（默认 30，须 {@code >= 1}）
     */
    private int logRetentionDays = 30;

    /**
     * 密钥轮换默认宽限小时数（默认 24，仅允许 0/1/6/24/72）
     */
    private int defaultGracePeriodHours = 24;

    /**
     * 出站 Webhook 投递、熔断与租约重试参数
     */
    private Webhook webhook = new Webhook();

    @Override
    public void afterPropertiesSet() {
        if (timestampToleranceSeconds < MIN_TIMESTAMP_TOLERANCE_SECONDS
                || timestampToleranceSeconds > MAX_TIMESTAMP_TOLERANCE_SECONDS) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.open-platform.timestamp-tolerance-seconds 必须位于 [30, 900] 秒范围内: "
                            + timestampToleranceSeconds
            );
        }
        if (maxBodySize == null || maxBodySize.toBytes() <= 0) {
            throw new IllegalArgumentException("ateng.solid.ext.open-platform.max-body-size 必须大于 0");
        }
        if (defaultRateLimitPerMinute <= 0) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.open-platform.default-rate-limit-per-minute 必须大于 0"
            );
        }
        if (cacheTtlSeconds < 0) {
            throw new IllegalArgumentException("ateng.solid.ext.open-platform.cache-ttl-seconds 不能为负数");
        }
        if (logRetentionDays < 1) {
            throw new IllegalArgumentException("ateng.solid.ext.open-platform.log-retention-days 必须大于等于 1");
        }
        if (defaultGracePeriodHours != 0
                && defaultGracePeriodHours != 1
                && defaultGracePeriodHours != 6
                && defaultGracePeriodHours != 24
                && defaultGracePeriodHours != 72) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.open-platform.default-grace-period-hours 仅支持 0/1/6/24/72: "
                            + defaultGracePeriodHours
            );
        }
        if (webhook == null) {
            webhook = new Webhook();
        }
        webhook.validate();
    }

    /**
     * 出站 Webhook 投递、熔断阈值与租约 CAS 重试参数。
     */
    @Data
    public static class Webhook {

        /**
         * 出站端点触发 {@code CIRCUIT_OPEN} 的连续正式投递失败阈值（默认 10）
         */
        private int circuitBreakerThreshold = 10;

        /**
         * 正式事件默认最大自动退避重试次数（默认 5，范围 0~5）
         */
        private int maxRetries = 5;

        /**
         * 定时重试扫描器单轮捞取上限（默认 50）
         */
        private int retryPollBatchSize = 50;

        /**
         * 重试任务抢占 {@code RETRYING} 独占租约秒数（默认 300s / 5m）
         */
        private long retryLeaseSeconds = 300L;

        void validate() {
            if (circuitBreakerThreshold < 1) {
                throw new IllegalArgumentException(
                        "ateng.solid.ext.open-platform.webhook.circuit-breaker-threshold 必须大于等于 1"
                );
            }
            if (maxRetries < 0 || maxRetries > 5) {
                throw new IllegalArgumentException(
                        "ateng.solid.ext.open-platform.webhook.max-retries 必须位于 [0, 5] 范围内"
                );
            }
            if (retryPollBatchSize < 1) {
                throw new IllegalArgumentException(
                        "ateng.solid.ext.open-platform.webhook.retry-poll-batch-size 必须大于等于 1"
                );
            }
            if (retryLeaseSeconds < 10) {
                throw new IllegalArgumentException(
                        "ateng.solid.ext.open-platform.webhook.retry-lease-seconds 必须大于等于 10 秒"
                );
            }
        }
    }
}
