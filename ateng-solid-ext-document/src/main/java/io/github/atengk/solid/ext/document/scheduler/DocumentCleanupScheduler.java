package io.github.atengk.solid.ext.document.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.storage.model.PrefixCleanupResult;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.spi.document.DocumentRetentionPolicy;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.mapper.ExtDocRecordMapper;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.support.DocumentObjectKeySupport;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 文档中心每日低峰（默认 {@code 03:55}）三阶段正交清理调度器。
 * <p>
 * 严格遵循三阶段正交保护边界：
 * 1) 到期仅清理非 {@code PERMANENT} 产物对象并置 {@code artifact_cleaned=1}（绝不篡改 {@code status}）；
 * 2) 超出台账保留期后仅物理删除非 {@code PERMANENT} 历史记录；
 * 3) 仅对 {@code doc/tmp-input/}、{@code doc/artifact/trial/} 与 {@code doc/artifact/standard/}
 * 执行编程式孤儿前缀清扫，严禁触碰 {@code permanent/}、{@code template/}、{@code seal/}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
public class DocumentCleanupScheduler {

    /**
     * 分布式防重入互斥锁键名
     */
    public static final String CLEANUP_LOCK_KEY = "solid:ext:document:cleanup-lock";

    /**
     * 单轮最大分页扫描批次数
     */
    public static final int MAX_BATCHES = 500;

    private static final Duration LOCK_TTL = Duration.ofMinutes(30);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final List<String> CLEANABLE_POLICIES = List.of(
            DocumentRetentionPolicy.TRIAL_TEMP.name(),
            DocumentRetentionPolicy.STANDARD.name()
    );

    private final ExtDocRecordMapper recordMapper;
    private final SolidExtDocumentProperties properties;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final DocCleanupLock cleanupLock;
    private final Clock clock;

    /**
     * 构造文档中心正交定时清理调度器。
     *
     * @param recordMapper              文档归档台账 Mapper
     * @param properties                扩展强类型配置属性
     * @param storageOperationsProvider 可选对象存储操作模板
     * @param cleanupLockProvider       可选分布式锁（缺失时平滑回退本地内存锁）
     * @param clock                     时钟实例（用于测试注入固定时间）
     */
    public DocumentCleanupScheduler(
            ExtDocRecordMapper recordMapper,
            SolidExtDocumentProperties properties,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<DocCleanupLock> cleanupLockProvider,
            Clock clock
    ) {
        this.recordMapper = recordMapper;
        this.properties = properties;
        this.storageOperationsProvider = storageOperationsProvider;
        DocCleanupLock resolved = cleanupLockProvider != null ? cleanupLockProvider.getIfAvailable() : null;
        this.cleanupLock = resolved != null ? resolved : new LocalDocCleanupLock();
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    /**
     * 每日低峰定时清理入口（默认 {@code 03:55} 触发，避开 {@code 04:05} 等其他扩展清理窗口）。
     */
    @Scheduled(cron = "${ateng.solid.ext.document.cleanup-cron:0 55 3 * * ?}")
    public void scheduledCleanup() {
        runCleanup();
    }

    /**
     * 立即执行一轮三阶段正交清理（跨全租户作用域运行，严格排除 {@code PERMANENT}、模板与印章前缀）。
     *
     * @return 本轮清理统计摘要
     */
    public CleanupSummary runCleanup() {
        if (!properties.isEnabled()) {
            return new CleanupSummary(0L, 0L, 0L, 0L, 0L, false);
        }
        String lockToken = UUID.randomUUID().toString();
        if (!cleanupLock.tryAcquire(CLEANUP_LOCK_KEY, lockToken, LOCK_TTL)) {
            log.debug("未抢占到文档中心清理互斥锁，跳过本轮执行");
            return new CleanupSummary(0L, 0L, 0L, 0L, 0L, false);
        }
        try {
            StorageOperations storage = storageOperationsProvider != null
                    ? storageOperationsProvider.getIfAvailable()
                    : null;
            int batchSize = Math.min(2000, Math.max(1, properties.getCleanupBatchSize()));
            LocalDateTime now = LocalDateTime.now(clock.withZone(SHANGHAI_ZONE));

            return TenantContextHolder.runWithoutTenant(() -> {
                long cleanedArtifacts = storage != null
                        ? cleanExpiredArtifacts(storage, now, batchSize)
                        : 0L;
                long deletedRecords = properties.getRecordRetentionDays() > 0
                        ? deleteExpiredRecords(storage, now.minusDays(properties.getRecordRetentionDays()), batchSize)
                        : 0L;
                long sweptTmp = 0L;
                long sweptTrial = 0L;
                long sweptStandard = 0L;
                if (storage != null) {
                    Duration tmpTtl = properties.getTmpInputOrphanTtl() != null
                            ? properties.getTmpInputOrphanTtl()
                            : Duration.ofHours(24);
                    Duration trialTtl = Duration.ofHours(Math.max(1, properties.getTrialRetentionHours()) * 2L);
                    Duration standardTtl = Duration.ofDays(Math.max(1, properties.getStandardRetentionDays()) + 1L);

                    sweptTmp = sweepPrefixQuietly(storage, DocumentObjectKeySupport.PREFIX_TMP_INPUT, tmpTtl);
                    sweptTrial = sweepPrefixQuietly(storage, DocumentObjectKeySupport.PREFIX_ARTIFACT_TRIAL, trialTtl);
                    sweptStandard = sweepPrefixQuietly(
                            storage, DocumentObjectKeySupport.PREFIX_ARTIFACT_STANDARD, standardTtl
                    );
                } else {
                    log.warn("对象存储服务未启用，本轮仅执行过期台账扫描，跳过对象与前缀孤儿清扫");
                }
                if (cleanedArtifacts > 0L || deletedRecords > 0L
                        || sweptTmp > 0L || sweptTrial > 0L || sweptStandard > 0L) {
                    log.info("文档中心正交清理完成 [cleanedArtifacts={}, deletedRecords={}, "
                                    + "sweptTmp={}, sweptTrial={}, sweptStandard={}]",
                            cleanedArtifacts, deletedRecords, sweptTmp, sweptTrial, sweptStandard);
                }
                return new CleanupSummary(
                        cleanedArtifacts, deletedRecords, sweptTmp, sweptTrial, sweptStandard, true
                );
            });
        } finally {
            cleanupLock.release(CLEANUP_LOCK_KEY, lockToken);
        }
    }

    private long cleanExpiredArtifacts(StorageOperations storage, LocalDateTime now, int batchSize) {
        long totalCleaned = 0L;
        long lastId = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            final long cursorId = lastId;
            Page<ExtDocRecord> page = recordMapper.selectPage(
                    new Page<>(1, batchSize, false),
                    Wrappers.<ExtDocRecord>lambdaQuery()
                            .select(ExtDocRecord::getId, ExtDocRecord::getArtifactObjectKey)
                            .eq(ExtDocRecord::getArtifactCleaned, 0)
                            .in(ExtDocRecord::getRetentionPolicy, CLEANABLE_POLICIES)
                            .lt(ExtDocRecord::getArtifactExpireTime, now)
                            .gt(ExtDocRecord::getId, cursorId)
                            .orderByAsc(ExtDocRecord::getId)
            );
            List<ExtDocRecord> rows = page != null ? page.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (ExtDocRecord row : rows) {
                if (row.getId() != null && row.getId() > lastId) {
                    lastId = row.getId();
                }
                if (deleteObjectForExpiry(storage, row.getArtifactObjectKey())) {
                    // 仅置 artifact_cleaned=1，绝不修改原始执行 status 字段
                    int updated = recordMapper.update(
                            null,
                            Wrappers.<ExtDocRecord>lambdaUpdate()
                                    .set(ExtDocRecord::getArtifactCleaned, 1)
                                    .eq(ExtDocRecord::getId, row.getId())
                                    .eq(ExtDocRecord::getArtifactCleaned, 0)
                    );
                    totalCleaned += Math.max(0, updated);
                }
            }
            if (rows.size() < batchSize) {
                break;
            }
        }
        return totalCleaned;
    }

    private long deleteExpiredRecords(StorageOperations storage, LocalDateTime cutoff, int batchSize) {
        long totalDeleted = 0L;
        long lastId = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            final long cursorId = lastId;
            Page<ExtDocRecord> page = recordMapper.selectPage(
                    new Page<>(1, batchSize, false),
                    Wrappers.<ExtDocRecord>lambdaQuery()
                            .select(
                                    ExtDocRecord::getId,
                                    ExtDocRecord::getArtifactCleaned,
                                    ExtDocRecord::getArtifactObjectKey
                            )
                            .in(ExtDocRecord::getRetentionPolicy, CLEANABLE_POLICIES)
                            .lt(ExtDocRecord::getCreateTime, cutoff)
                            .gt(ExtDocRecord::getId, cursorId)
                            .orderByAsc(ExtDocRecord::getId)
            );
            List<ExtDocRecord> rows = page != null ? page.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            List<Long> deletableIds = new ArrayList<>(rows.size());
            for (ExtDocRecord row : rows) {
                if (row.getId() != null && row.getId() > lastId) {
                    lastId = row.getId();
                }
                if (row.getId() == null || row.getId() <= 0L) {
                    continue;
                }
                boolean alreadyCleaned = Objects.equals(row.getArtifactCleaned(), 1);
                if (!alreadyCleaned && storage != null && StringUtils.hasText(row.getArtifactObjectKey())) {
                    if (!deleteObjectForExpiry(storage, row.getArtifactObjectKey())) {
                        continue;
                    }
                }
                deletableIds.add(row.getId());
            }
            if (!deletableIds.isEmpty()) {
                int affected = recordMapper.deleteByIds(deletableIds);
                totalDeleted += Math.max(0, affected);
            }
            if (rows.size() < batchSize) {
                break;
            }
        }
        return totalDeleted;
    }

    private boolean deleteObjectForExpiry(StorageOperations storage, String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return true;
        }
        try {
            storage.delete(objectKey);
            return true;
        } catch (Exception ex) {
            log.warn("清理过期文档产物对象失败，留待下轮重试: objectKey={}, error={}", objectKey, ex.getMessage());
            return false;
        }
    }

    private long sweepPrefixQuietly(StorageOperations storage, String prefix, Duration ttl) {
        try {
            PrefixCleanupResult result = storage.cleanExpiredObjects(prefix, ttl);
            return result != null ? result.getDeletedCount() : 0L;
        } catch (Exception ex) {
            log.warn("执行文档对象前缀孤儿清扫失败: prefix={}, ttl={}, error={}", prefix, ttl, ex.getMessage());
            return 0L;
        }
    }

    /**
     * 文档中心单轮正交清理统计摘要。
     *
     * @param cleanedArtifacts      本次置 {@code artifact_cleaned=1} 的到期产物记录数
     * @param deletedRecords        本次物理删除的超保留期非永久台账行数
     * @param sweptTmpInputOrphans  {@code doc/tmp-input/} 孤儿清扫删除数
     * @param sweptTrialOrphans     {@code doc/artifact/trial/} 孤儿清扫删除数
     * @param sweptStandardOrphans  {@code doc/artifact/standard/} 孤儿清扫删除数
     * @param lockAcquired          是否成功获锁并执行本轮清理
     */
    public record CleanupSummary(
            long cleanedArtifacts,
            long deletedRecords,
            long sweptTmpInputOrphans,
            long sweptTrialOrphans,
            long sweptStandardOrphans,
            boolean lockAcquired
    ) {
    }
}
