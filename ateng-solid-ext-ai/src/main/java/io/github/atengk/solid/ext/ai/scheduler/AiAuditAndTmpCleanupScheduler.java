package io.github.atengk.solid.ext.ai.scheduler;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.storage.model.PrefixCleanupResult;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAuditLogMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.support.AiKbObjectKeySupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 每日凌晨低峰定时清理调度器（默认 {@code 04:00} 执行）：
 * <ul>
 *     <li>带分布式锁按批清理超过保留天数的 {@code ext_ai_audit_log}（配置 {@code <= 0} 时永久保留）；</li>
 *     <li>仅针对临时上传暂存前缀 {@code ext-ai/tmp/} 清理孤儿对象，绝不触碰永久归档目录 {@code ext-ai/kb/}。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class AiAuditAndTmpCleanupScheduler implements SchedulingConfigurer {

    /**
     * 分布式锁 Redis 键名
     */
    public static final String CLEANUP_LOCK_KEY = "solid:ext:ai:audit-cleanup-lock";

    private static final String DEFAULT_CRON = "0 0 4 * * ?";
    private static final Duration LOCK_TTL = Duration.ofMinutes(10);
    private static final int MAX_BATCHES_PER_RUN = 500;

    private final ExtAiAuditLogMapper auditLogMapper;
    private final SolidExtAiProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final AtomicBoolean localRunning = new AtomicBoolean(false);

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        String cron = properties != null && properties.getAudit() != null
                && StringUtils.hasText(properties.getAudit().getCleanupCron())
                ? properties.getAudit().getCleanupCron().trim()
                : DEFAULT_CRON;
        taskRegistrar.addCronTask(this::runDailyCleanup, cron);
    }

    /**
     * 执行单轮加锁审计流水过期分批删除与 {@code ext-ai/tmp/} 孤儿暂存文件清理。
     *
     * @return 本轮清理的过时审计记录行数
     */
    public int runDailyCleanup() {
        StringRedisTemplate redisTemplate = redisTemplateProvider != null
                ? redisTemplateProvider.getIfAvailable()
                : null;
        String lockToken = UUID.randomUUID().toString();
        if (!tryAcquireLock(redisTemplate, lockToken)) {
            return 0;
        }
        try {
            int deletedAuditCount = cleanupExpiredAuditLogs();
            cleanupExpiredTmpObjects();
            return deletedAuditCount;
        } finally {
            releaseLock(redisTemplate, lockToken);
        }
    }

    private int cleanupExpiredAuditLogs() {
        int retentionDays = properties != null && properties.getAudit() != null
                ? properties.getAudit().getRetentionDays()
                : 90;
        if (retentionDays <= 0) {
            return 0;
        }
        int batchSize = properties != null && properties.getAudit() != null
                && properties.getAudit().getCleanupBatchSize() > 0
                ? Math.min(properties.getAudit().getCleanupBatchSize(), 5000)
                : 1000;
        LocalDateTime cutoff = LocalDateTime.now().minusDays(retentionDays);
        int totalDeleted = 0;

        for (int round = 0; round < MAX_BATCHES_PER_RUN; round++) {
            List<Long> ids = auditLogMapper.selectExpiredIds(cutoff, batchSize);
            if (CollectionUtils.isEmpty(ids)) {
                break;
            }
            int affected = TenantContextHolder.runWithoutTenant(() -> auditLogMapper.deleteByIds(ids));
            totalDeleted += Math.max(0, affected);
            if (ids.size() < batchSize) {
                break;
            }
        }
        if (totalDeleted > 0) {
            log.info("每日低峰审计清理已完成: deletedAuditRows={}, retentionDays={}", totalDeleted, retentionDays);
        }
        return totalDeleted;
    }

    private void cleanupExpiredTmpObjects() {
        StorageOperations storage = storageOperationsProvider != null
                ? storageOperationsProvider.getIfAvailable()
                : null;
        if (storage == null) {
            return;
        }
        Duration ttl = properties != null && properties.getUpload() != null
                && properties.getUpload().getTmpOrphanTtl() != null
                ? properties.getUpload().getTmpOrphanTtl()
                : Duration.ofHours(24);
        if (ttl.isNegative() || ttl.isZero()) {
            return;
        }
        try {
            // 红线守卫：仅允许扫描与清理 ext-ai/tmp/，绝对禁止传入或触碰 ext-ai/kb/
            PrefixCleanupResult result = storage.cleanExpiredObjects(AiKbObjectKeySupport.TMP_PREFIX, ttl);
            if (result != null && result.getDeletedCount() > 0) {
                log.info("每日低峰临时上传孤儿对象清理完成: prefix={}, deletedCount={}",
                        AiKbObjectKeySupport.TMP_PREFIX, result.getDeletedCount());
            }
        } catch (Exception ex) {
            log.warn("清理 ext-ai/tmp/ 过期孤儿文件失败: error={}", ex.getMessage());
        }
    }

    private boolean tryAcquireLock(StringRedisTemplate redisTemplate, String token) {
        if (redisTemplate != null) {
            try {
                Boolean locked = redisTemplate.opsForValue().setIfAbsent(CLEANUP_LOCK_KEY, token, LOCK_TTL);
                return Boolean.TRUE.equals(locked);
            } catch (Exception ex) {
                log.warn("获取每日审计清理 Redis 分布式锁失败，降级本地互斥锁: {}", ex.getMessage());
            }
        }
        return localRunning.compareAndSet(false, true);
    }

    private void releaseLock(StringRedisTemplate redisTemplate, String token) {
        localRunning.set(false);
        if (redisTemplate == null) {
            return;
        }
        try {
            String current = redisTemplate.opsForValue().get(CLEANUP_LOCK_KEY);
            if (token.equals(current)) {
                redisTemplate.delete(CLEANUP_LOCK_KEY);
            }
        } catch (Exception ex) {
            log.debug("释放每日审计清理分布式锁异常（将在 TTL 后自动过期）: {}", ex.getMessage());
        }
    }
}
