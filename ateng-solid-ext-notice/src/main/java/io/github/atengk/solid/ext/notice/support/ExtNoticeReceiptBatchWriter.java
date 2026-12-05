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

    /**
     * 单条通知幂等标记为已读（若存在回执则更新未读项，若全员公告尚未落库回执则惰性补插且以冲突兜底）。
     *
     * @param tenantId 归属租户主键
     * @param noticeId 通知主键
     * @param userId   用户主键
     * @param existing 已有回执记录（可空）
     * @param now      当前时间
     * @return 更新或补插后生效的已读回执（包含首次已读时间）
     */
    @Transactional(rollbackFor = Exception.class)
    public ExtNoticeReceipt markSingleReadIdempotently(
            Long tenantId,
            Long noticeId,
            Long userId,
            ExtNoticeReceipt existing,
            LocalDateTime now
    ) {
        LocalDateTime stamp = now != null ? now : LocalDateTime.now();
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            if (existing != null) {
                if (Integer.valueOf(1).equals(existing.getIsRead())) {
                    return existing;
                }
                extNoticeReceiptMapper.update(
                        null,
                        Wrappers.<ExtNoticeReceipt>lambdaUpdate()
                                .eq(ExtNoticeReceipt::getId, existing.getId())
                                .eq(ExtNoticeReceipt::getTenantId, tenantId)
                                .eq(ExtNoticeReceipt::getUserId, userId)
                                .eq(ExtNoticeReceipt::getIsRead, 0)
                                .set(ExtNoticeReceipt::getIsRead, 1)
                                .set(ExtNoticeReceipt::getReadTime, stamp)
                                .set(ExtNoticeReceipt::getUpdateTime, stamp)
                );
                return loadSingleReceipt(tenantId, noticeId, userId);
            }

            ExtNoticeReceipt receipt = buildReadReceipt(tenantId, noticeId, userId, stamp);
            try {
                extNoticeReceiptMapper.insert(receipt);
                return receipt;
            } catch (DuplicateKeyException dupEx) {
                extNoticeReceiptMapper.update(
                        null,
                        Wrappers.<ExtNoticeReceipt>lambdaUpdate()
                                .eq(ExtNoticeReceipt::getTenantId, tenantId)
                                .eq(ExtNoticeReceipt::getNoticeId, noticeId)
                                .eq(ExtNoticeReceipt::getUserId, userId)
                                .eq(ExtNoticeReceipt::getIsRead, 0)
                                .set(ExtNoticeReceipt::getIsRead, 1)
                                .set(ExtNoticeReceipt::getReadTime, stamp)
                                .set(ExtNoticeReceipt::getUpdateTime, stamp)
                );
                return loadSingleReceipt(tenantId, noticeId, userId);
            }
        });
    }

    /**
     * 单条通知个人隐藏幂等写入（严禁修改 {@code is_read} 与 {@code read_time}，防伪造已读统计）。
     *
     * @param tenantId 归属租户主键
     * @param noticeId 通知主键
     * @param userId   用户主键
     * @param existing 已有回执记录（可空）
     * @param now      当前时间
     */
    @Transactional(rollbackFor = Exception.class)
    public void hideSingleIdempotently(
            Long tenantId,
            Long noticeId,
            Long userId,
            ExtNoticeReceipt existing,
            LocalDateTime now
    ) {
        LocalDateTime stamp = now != null ? now : LocalDateTime.now();
        TenantContextHolder.runWithTenant(tenantId, () -> {
            if (existing != null) {
                if (Integer.valueOf(1).equals(existing.getIsHidden())) {
                    return;
                }
                extNoticeReceiptMapper.update(
                        null,
                        Wrappers.<ExtNoticeReceipt>lambdaUpdate()
                                .eq(ExtNoticeReceipt::getId, existing.getId())
                                .eq(ExtNoticeReceipt::getTenantId, tenantId)
                                .eq(ExtNoticeReceipt::getUserId, userId)
                                .eq(ExtNoticeReceipt::getIsHidden, 0)
                                .set(ExtNoticeReceipt::getIsHidden, 1)
                                .set(ExtNoticeReceipt::getHiddenTime, stamp)
                                .set(ExtNoticeReceipt::getUpdateTime, stamp)
                );
                return;
            }

            ExtNoticeReceipt hidden = buildHiddenUnreadReceipt(tenantId, noticeId, userId, stamp);
            try {
                extNoticeReceiptMapper.insert(hidden);
            } catch (DuplicateKeyException dupEx) {
                extNoticeReceiptMapper.update(
                        null,
                        Wrappers.<ExtNoticeReceipt>lambdaUpdate()
                                .eq(ExtNoticeReceipt::getTenantId, tenantId)
                                .eq(ExtNoticeReceipt::getNoticeId, noticeId)
                                .eq(ExtNoticeReceipt::getUserId, userId)
                                .eq(ExtNoticeReceipt::getIsHidden, 0)
                                .set(ExtNoticeReceipt::getIsHidden, 1)
                                .set(ExtNoticeReceipt::getHiddenTime, stamp)
                                .set(ExtNoticeReceipt::getUpdateTime, stamp)
                );
            }
        });
    }

    /**
     * 两步法全部已读：第一步批量更新可见已有未读回执，第二步为缺失回执的全员公告分批幂等补插已读回执。
     *
     * @param tenantId        归属租户主键
     * @param userId          用户主键
     * @param receiptIds      待更新的已有未读回执主键列表
     * @param missingAllIds   尚未落库回执的全员已发布公告主键列表
     * @param now             时间戳
     * @param configuredBatch 单批上限
     */
    @Transactional(rollbackFor = Exception.class)
    public void executeReadAllTwoStepIdempotently(
            Long tenantId,
            Long userId,
            List<Long> receiptIds,
            List<Long> missingAllIds,
            LocalDateTime now,
            int configuredBatch
    ) {
        LocalDateTime stamp = now != null ? now : LocalDateTime.now();
        int safeChunkSize = Math.min(Math.max(1, configuredBatch), ExtNoticeContextSupport.MAX_SQL_CHUNK_SIZE);

        TenantContextHolder.runWithTenant(tenantId, () -> {
            // 1. 批量更新已存在的可见未读回执
            if (!CollectionUtils.isEmpty(receiptIds)) {
                for (List<Long> chunk : ExtNoticeContextSupport.partition(receiptIds, safeChunkSize)) {
                    extNoticeReceiptMapper.update(
                            null,
                            Wrappers.<ExtNoticeReceipt>lambdaUpdate()
                                    .eq(ExtNoticeReceipt::getTenantId, tenantId)
                                    .eq(ExtNoticeReceipt::getUserId, userId)
                                    .in(ExtNoticeReceipt::getId, chunk)
                                    .eq(ExtNoticeReceipt::getIsRead, 0)
                                    .set(ExtNoticeReceipt::getIsRead, 1)
                                    .set(ExtNoticeReceipt::getReadTime, stamp)
                                    .set(ExtNoticeReceipt::getUpdateTime, stamp)
                    );
                }
            }

            // 2. 分批为缺失回执的 ALL 公告惰性补插已读回执（唯一键冲突自动收敛为幂等更新）
            if (!CollectionUtils.isEmpty(missingAllIds)) {
                for (List<Long> chunk : ExtNoticeContextSupport.partition(missingAllIds, safeChunkSize)) {
                    writeReadAllNoticeChunkIdempotently(tenantId, userId, chunk, stamp);
                }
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

    private void writeReadAllNoticeChunkIdempotently(
            Long tenantId,
            Long userId,
            List<Long> noticeChunk,
            LocalDateTime stamp
    ) {
        List<ExtNoticeReceipt> existingRows = extNoticeReceiptMapper.selectList(
                Wrappers.<ExtNoticeReceipt>lambdaQuery()
                        .select(ExtNoticeReceipt::getNoticeId)
                        .eq(ExtNoticeReceipt::getTenantId, tenantId)
                        .eq(ExtNoticeReceipt::getUserId, userId)
                        .in(ExtNoticeReceipt::getNoticeId, noticeChunk)
        );
        Set<Long> existingNoticeIds = new HashSet<>(existingRows.size());
        for (ExtNoticeReceipt row : existingRows) {
            if (row.getNoticeId() != null) {
                existingNoticeIds.add(row.getNoticeId());
            }
        }

        List<ExtNoticeReceipt> toInsert = new ArrayList<>(noticeChunk.size());
        for (Long noticeId : noticeChunk) {
            if (noticeId != null && !existingNoticeIds.contains(noticeId)) {
                toInsert.add(buildReadReceipt(tenantId, noticeId, userId, stamp));
            }
        }
        if (toInsert.isEmpty()) {
            return;
        }

        try {
            BatchUtil.insertBatch(extNoticeReceiptMapper, toInsert);
        } catch (DuplicateKeyException dupEx) {
            for (ExtNoticeReceipt item : toInsert) {
                try {
                    extNoticeReceiptMapper.insert(item);
                } catch (DuplicateKeyException ignored) {
                    extNoticeReceiptMapper.update(
                            null,
                            Wrappers.<ExtNoticeReceipt>lambdaUpdate()
                                    .eq(ExtNoticeReceipt::getTenantId, tenantId)
                                    .eq(ExtNoticeReceipt::getNoticeId, item.getNoticeId())
                                    .eq(ExtNoticeReceipt::getUserId, userId)
                                    .eq(ExtNoticeReceipt::getIsRead, 0)
                                    .set(ExtNoticeReceipt::getIsRead, 1)
                                    .set(ExtNoticeReceipt::getReadTime, stamp)
                                    .set(ExtNoticeReceipt::getUpdateTime, stamp)
                    );
                }
            }
        }
    }

    private ExtNoticeReceipt loadSingleReceipt(Long tenantId, Long noticeId, Long userId) {
        return extNoticeReceiptMapper.selectOne(
                Wrappers.<ExtNoticeReceipt>lambdaQuery()
                        .eq(ExtNoticeReceipt::getTenantId, tenantId)
                        .eq(ExtNoticeReceipt::getNoticeId, noticeId)
                        .eq(ExtNoticeReceipt::getUserId, userId)
        );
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

    private static ExtNoticeReceipt buildReadReceipt(
            Long tenantId,
            Long noticeId,
            Long userId,
            LocalDateTime stamp
    ) {
        ExtNoticeReceipt receipt = new ExtNoticeReceipt();
        receipt.setTenantId(tenantId);
        receipt.setNoticeId(noticeId);
        receipt.setUserId(userId);
        receipt.setIsRead(1);
        receipt.setReadTime(stamp);
        receipt.setIsHidden(0);
        receipt.setCreateTime(stamp);
        receipt.setUpdateTime(stamp);
        return receipt;
    }

    private static ExtNoticeReceipt buildHiddenUnreadReceipt(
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
        receipt.setReadTime(null);
        receipt.setIsHidden(1);
        receipt.setHiddenTime(stamp);
        receipt.setCreateTime(stamp);
        receipt.setUpdateTime(stamp);
        return receipt;
    }
}
