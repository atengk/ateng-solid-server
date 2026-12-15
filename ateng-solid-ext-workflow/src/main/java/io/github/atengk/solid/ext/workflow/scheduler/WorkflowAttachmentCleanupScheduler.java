package io.github.atengk.solid.ext.workflow.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.storage.model.PrefixCleanupResult;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentSecurityGuard;
import io.github.atengk.solid.ext.workflow.entity.ExtWfAttachment;
import io.github.atengk.solid.ext.workflow.enums.WorkflowAttachmentStatus;
import io.github.atengk.solid.ext.workflow.mapper.ExtWfAttachmentMapper;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 审批草稿态（{@code DRAFT}）孤儿附件每日低峰清理与 {@code B67} 临时前缀兜底清扫调度器（默认 {@code 03:55}）。
 * <p>
 * 仅扫描 {@code status = 'DRAFT'} 且超过 {@code draftRetention}（默认 {@code 24h}）的未绑定草稿附件，
 * 先删除底层存储对象再物理删除 {@code ext_wf_attachment} 记录，绝不误伤长期保存的 {@code BOUND} 审批附件；
 * 同时对临时暂存前缀调用 {@link StorageOperations#cleanExpiredObjects} 兜底清扫。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class WorkflowAttachmentCleanupScheduler {

    /**
     * Redis 分布式防重入清理锁键名
     */
    public static final String CLEANUP_LOCK_KEY = "solid:ext:workflow:attachment-cleanup-lock";

    /**
     * 单批扫描处理记录上限
     */
    public static final int BATCH_SIZE = 500;

    /**
     * 单轮最大批次数防护
     */
    public static final int MAX_BATCHES = 200;

    private static final Duration LOCK_TTL = Duration.ofMinutes(20);

    private final ExtWfAttachmentMapper attachmentMapper;
    private final SolidExtWorkflowProperties properties;
    private final WorkflowDistributedLock distributedLock;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final Clock clock;

    /**
     * 每日低峰定时任务入口（默认 {@code 03:55}）。
     */
    @Scheduled(cron = "${ateng.solid.ext.workflow.attachment.cleanup-cron:0 55 3 * * ?}")
    public void scheduledCleanup() {
        runCleanup();
    }

    /**
     * 立即执行一次过期 {@code DRAFT} 孤儿附件分批物理清理与临时前缀 TTL 兜底清扫。
     *
     * @return 清理统计结果摘要
     */
    public CleanupSummary runCleanup() {
        if (!properties.isEnabled()) {
            return new CleanupSummary(0L, 0L, false);
        }
        String lockToken = UUID.randomUUID().toString();
        if (!distributedLock.tryAcquire(CLEANUP_LOCK_KEY, lockToken, LOCK_TTL)) {
            return new CleanupSummary(0L, 0L, false);
        }
        try {
            Duration retention = properties.getAttachment().getDraftRetention() != null
                    ? properties.getAttachment().getDraftRetention()
                    : Duration.ofHours(24);
            LocalDateTime cutoff = LocalDateTime.now(clock.withZone(WorkflowContextSupport.SHANGHAI_ZONE))
                    .minus(retention);
            StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;

            return TenantContextHolder.runWithoutTenant(() -> {
                long deletedDrafts = purgeExpiredDrafts(storage, cutoff);
                long sweptTempOrphans = cleanTempPrefixOrphans(storage, retention);
                if (deletedDrafts > 0L || sweptTempOrphans > 0L) {
                    log.info("审批附件低峰孤儿清理完成 [deletedDrafts={}, sweptTempOrphans={}]",
                            deletedDrafts, sweptTempOrphans);
                }
                return new CleanupSummary(deletedDrafts, sweptTempOrphans, true);
            });
        } finally {
            distributedLock.release(CLEANUP_LOCK_KEY, lockToken);
        }
    }

    private long purgeExpiredDrafts(StorageOperations storage, LocalDateTime cutoff) {
        long totalDeleted = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            Page<ExtWfAttachment> page = attachmentMapper.selectPage(
                    new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ExtWfAttachment>lambdaQuery()
                            .select(ExtWfAttachment::getId, ExtWfAttachment::getObjectKey)
                            .eq(ExtWfAttachment::getStatus, WorkflowAttachmentStatus.DRAFT.getCode())
                            .lt(ExtWfAttachment::getCreateTime, cutoff)
                            .orderByAsc(ExtWfAttachment::getCreateTime)
                            .orderByAsc(ExtWfAttachment::getId)
            );
            List<ExtWfAttachment> rows = page != null ? page.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            List<Long> deletableIds = new ArrayList<>(rows.size());
            for (ExtWfAttachment row : rows) {
                if (row == null || row.getId() == null) {
                    continue;
                }
                if (deleteObjectQuietly(storage, row.getObjectKey())) {
                    deletableIds.add(row.getId());
                }
            }
            if (deletableIds.isEmpty()) {
                break;
            }
            int affected = attachmentMapper.delete(
                    Wrappers.<ExtWfAttachment>lambdaQuery()
                            .in(ExtWfAttachment::getId, deletableIds)
                            .eq(ExtWfAttachment::getStatus, WorkflowAttachmentStatus.DRAFT.getCode())
            );
            totalDeleted += Math.max(0, affected);
            if (rows.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalDeleted;
    }

    private long cleanTempPrefixOrphans(StorageOperations storage, Duration retention) {
        if (storage == null) {
            return 0L;
        }
        try {
            PrefixCleanupResult result = storage.cleanExpiredObjects(
                    WorkflowAttachmentSecurityGuard.TEMP_CLEANUP_PREFIX, retention);
            return result != null ? result.getDeletedCount() : 0L;
        } catch (Exception ex) {
            log.warn("编程式清扫审批临时前缀孤儿对象异常: error={}", ex.getMessage(), ex);
            return 0L;
        }
    }

    private static boolean deleteObjectQuietly(StorageOperations storage, String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return true;
        }
        if (storage == null) {
            return false;
        }
        try {
            storage.delete(objectKey);
            return true;
        } catch (Exception ex) {
            log.warn("删除过期审批草稿附件存储对象失败: objectKey={}, error={}", objectKey, ex.getMessage());
            return false;
        }
    }

    /**
     * 清理执行摘要。
     *
     * @param deletedDrafts    物理删库并清理对象的过期 DRAFT 附件数
     * @param sweptTempOrphans B67 前缀兜底清理的临时对象数
     * @param lockAcquired     本节点是否获得分布式锁
     */
    public record CleanupSummary(long deletedDrafts, long sweptTempOrphans, boolean lockAcquired) {
    }
}
