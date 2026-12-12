package io.github.atengk.solid.ext.open.platform.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenCallLog;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhookLog;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenCallLogMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookLogMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 开放平台双审计台账表（{@code ext_open_call_log} 与 {@code ext_open_webhook_log}）每日低峰分批物理清理调度器。
 * <p>
 * 每天凌晨 {@code 03:30} 抢占 Redis 分布式防重入锁后，按 {@code log-retention-days}（默认 30 天）
 * 与标准 ANSI 两步法（单批最多 1000 条）分批物理清理过期记录，防长事务锁表与主从同步延迟。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
@RequiredArgsConstructor
public class OpenPlatformLogCleanupScheduler {

    /**
     * Redis 分布式防重入锁键名
     */
    public static final String CLEANUP_LOCK_KEY = "solid:ext:open-platform:log-cleanup-lock";

    /**
     * 单批主键删除数量上限（ANSI 两步法防大事务）
     */
    public static final int BATCH_SIZE = 1000;

    private static final int MAX_BATCHES_PER_TABLE = 500;
    private static final Duration LOCK_TTL = Duration.ofMinutes(30);
    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final ExtOpenCallLogMapper callLogMapper;
    private final ExtOpenWebhookLogMapper webhookLogMapper;
    private final SolidExtOpenPlatformProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final Clock clock;

    /**
     * 每天 03:30 执行过期审计日志分批清理。
     */
    @Scheduled(cron = "0 30 3 * * ?")
    public void scheduledCleanup() {
        cleanExpiredLogs();
    }

    /**
     * 立即执行双日志表过期记录物理分批清理（若装配 Redis 则先抢占分布式互斥锁）。
     *
     * @return 本轮清理统计结果
     */
    public CleanupSummary cleanExpiredLogs() {
        if (!properties.isEnabled()) {
            return new CleanupSummary(0L, 0L, false);
        }
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        String lockToken = UUID.randomUUID().toString();
        if (redisTemplate != null && !tryAcquireDistributedLock(redisTemplate, lockToken)) {
            log.debug("未抢占到开放平台日志清理分布式锁，跳过本节点本轮清理");
            return new CleanupSummary(0L, 0L, false);
        }
        try {
            int retentionDays = Math.max(1, properties.getLogRetentionDays());
            LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(retentionDays);
            return TenantContextHolder.runWithoutTenant(() -> {
                long deletedCallLogs = cleanExpiredCallLogsBefore(cutoff);
                long deletedWebhookLogs = cleanExpiredWebhookLogsBefore(cutoff);
                if (deletedCallLogs > 0L || deletedWebhookLogs > 0L) {
                    log.info("开放平台双日志表低峰物理清理完成 [cutoff={}, deletedCallLogs={}, deletedWebhookLogs={}]",
                            cutoff, deletedCallLogs, deletedWebhookLogs);
                }
                return new CleanupSummary(deletedCallLogs, deletedWebhookLogs, true);
            });
        } finally {
            if (redisTemplate != null) {
                releaseDistributedLock(redisTemplate, lockToken);
            }
        }
    }

    private long cleanExpiredCallLogsBefore(LocalDateTime cutoff) {
        long totalDeleted = 0L;
        for (int round = 0; round < MAX_BATCHES_PER_TABLE; round++) {
            Page<ExtOpenCallLog> idPage = callLogMapper.selectPage(
                    new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ExtOpenCallLog>lambdaQuery()
                            .select(ExtOpenCallLog::getId)
                            .lt(ExtOpenCallLog::getCreateTime, cutoff)
                            .orderByAsc(ExtOpenCallLog::getCreateTime)
                            .orderByAsc(ExtOpenCallLog::getId)
            );
            List<ExtOpenCallLog> rows = idPage != null ? idPage.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            List<Long> ids = rows.stream()
                    .map(ExtOpenCallLog::getId)
                    .filter(id -> id != null && id > 0L)
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            int affected = callLogMapper.deleteByIds(ids);
            totalDeleted += Math.max(0, affected);
            if (rows.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalDeleted;
    }

    private long cleanExpiredWebhookLogsBefore(LocalDateTime cutoff) {
        long totalDeleted = 0L;
        for (int round = 0; round < MAX_BATCHES_PER_TABLE; round++) {
            Page<ExtOpenWebhookLog> idPage = webhookLogMapper.selectPage(
                    new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ExtOpenWebhookLog>lambdaQuery()
                            .select(ExtOpenWebhookLog::getId)
                            .lt(ExtOpenWebhookLog::getCreateTime, cutoff)
                            .orderByAsc(ExtOpenWebhookLog::getCreateTime)
                            .orderByAsc(ExtOpenWebhookLog::getId)
            );
            List<ExtOpenWebhookLog> rows = idPage != null ? idPage.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            List<Long> ids = rows.stream()
                    .map(ExtOpenWebhookLog::getId)
                    .filter(id -> id != null && id > 0L)
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            int affected = webhookLogMapper.deleteByIds(ids);
            totalDeleted += Math.max(0, affected);
            if (rows.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalDeleted;
    }

    private static boolean tryAcquireDistributedLock(StringRedisTemplate redisTemplate, String token) {
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(CLEANUP_LOCK_KEY, token, LOCK_TTL);
            return Boolean.TRUE.equals(acquired);
        } catch (Exception ex) {
            log.warn("抢占开放平台日志清理分布式锁失败，取消本轮清理以策安全: error={}", ex.getMessage());
            return false;
        }
    }

    private static void releaseDistributedLock(StringRedisTemplate redisTemplate, String token) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, Collections.singletonList(CLEANUP_LOCK_KEY), token);
        } catch (Exception ex) {
            log.warn("释放开放平台日志清理分布式锁失败: error={}", ex.getMessage());
        }
    }

    /**
     * 双日志表物理清理执行摘要。
     *
     * @param deletedCallLogs    本次清理的入站调用日志条数
     * @param deletedWebhookLogs 本次清理的出站 Webhook 日志条数
     * @param lockAcquired       是否成功获得清理执行权
     */
    public record CleanupSummary(long deletedCallLogs, long deletedWebhookLogs, boolean lockAcquired) {
    }
}
