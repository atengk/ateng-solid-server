package io.github.atengk.solid.ext.notice.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.mybatisplus.util.BatchUtil;
import io.github.atengk.solid.ext.notice.entity.ExtNoticeReceipt;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeReceiptMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 通知回执跨库零方言分批幂等写入器（全标准 SQL 批查补插与唯一键冲突兜底，兼容 MySQL / PostgreSQL / H2）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Slf4j
@RequiredArgsConstructor
public class ExtNoticeReceiptBatchWriter {

    private final ExtNoticeReceiptMapper extNoticeReceiptMapper;

    /**
     * 为定向投递通知分批幂等预写未读且未隐藏的回执记录（显式切入目标租户上下文）。
     *
     * @param tenantId         所属租户主键
     * @param noticeId         通知主键
     * @param recipientUserIds 去重后的接收人主键列表
     * @param now              时间戳
     * @param configuredBatch  配置单批上限
     */
    @Transactional(rollbackFor = Exception.class)
    public void ensureTargetedReceipts(
            Long tenantId,
            Long noticeId,
            List<Long> recipientUserIds,
            LocalDateTime now,
            int configuredBatch
    ) {
        if (tenantId == null || noticeId == null || CollectionUtils.isEmpty(recipientUserIds)) {
            return;
        }
        int safeChunkSize = Math.min(Math.max(1, configuredBatch), ExtNoticeContextSupport.MAX_SQL_CHUNK_SIZE);
        LocalDateTime stamp = now != null ? now : LocalDateTime.now();

        TenantContextHolder.runWithTenant(tenantId, () -> {
            for (List<Long> chunk : ExtNoticeContextSupport.partition(recipientUserIds, safeChunkSize)) {
                writeChunkIdempotently(tenantId, noticeId, chunk, stamp);
            }
        });
    }

    private void writeChunkIdempotently(Long tenantId, Long noticeId, List<Long> userChunk, LocalDateTime stamp) {
        // 1. 先按分块查询已存在配对，避免直接全量盲插触发大量唯一冲突日志
        List<ExtNoticeReceipt> existingRows = extNoticeReceiptMapper.selectList(
                Wrappers.<ExtNoticeReceipt>lambdaQuery()
                        .select(ExtNoticeReceipt::getUserId)
                        .eq(ExtNoticeReceipt::getTenantId, tenantId)
                        .eq(ExtNoticeReceipt::getNoticeId, noticeId)
                        .in(ExtNoticeReceipt::getUserId, userChunk)
        );
        Set<Long> existingUserIds = new HashSet<>(existingRows.size());
        for (ExtNoticeReceipt row : existingRows) {
            if (row.getUserId() != null) {
                existingUserIds.add(row.getUserId());
            }
        }

        // 2. 仅构造缺失接收人的回执实体
        List<ExtNoticeReceipt> toInsert = new ArrayList<>(userChunk.size());
        for (Long userId : userChunk) {
            if (userId != null && !existingUserIds.contains(userId)) {
                toInsert.add(buildUnreadReceipt(tenantId, noticeId, userId, stamp));
            }
        }
        if (toInsert.isEmpty()) {
            return;
        }

        // 3. 批插遇到并发重放唯一键冲突时，自动降级为逐行幂等插入跳过已有记录
        try {
            BatchUtil.insertBatch(extNoticeReceiptMapper, toInsert);
        } catch (DuplicateKeyException dupEx) {
            log.debug("分批预写通知回执出现并发唯一键冲突，转为逐行幂等补写 [tenantId={}, noticeId={}]", tenantId, noticeId);
            for (ExtNoticeReceipt item : toInsert) {
                try {
                    extNoticeReceiptMapper.insert(item);
                } catch (DuplicateKeyException ignored) {
                    // 幂等忽略已由并发线程写入的 (tenant_id, notice_id, user_id) 配对
                }
            }
        }
    }

    private static ExtNoticeReceipt buildUnreadReceipt(
            Long tenantId,
            Long noticeId,
            Long userId,
            LocalDateTime stamp
    ) {
        ExtNoticeReceipt receipt = new ExtNoticeReceipt();
        receipt.setTenantId(tenantId);
        receipt.setNoticeId(noticeId);
        receipt.setUserId(userId);
        receipt.setIsRead(0);
        receipt.setIsHidden(0);
        receipt.setCreateTime(stamp);
        receipt.setUpdateTime(stamp);
        return receipt;
    }
}
