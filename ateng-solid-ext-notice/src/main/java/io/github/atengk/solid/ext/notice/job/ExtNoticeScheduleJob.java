package io.github.atengk.solid.ext.notice.job;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;
import io.github.atengk.solid.ext.notice.enums.NoticeStatusEnum;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.service.ExtNoticeManageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 通知公告跨租户定时发布扫描调度任务（按固定轮询周期扫描到期定时记录并切租户 CAS 实时触发）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Slf4j
@RequiredArgsConstructor
public class ExtNoticeScheduleJob {

    private static final int MAX_SCAN_BATCH_SIZE = 100;

    private final ExtNoticeMapper extNoticeMapper;
    private final ExtNoticeManageService extNoticeManageService;

    /**
     * 跨租户扫描并逐条触发所有已到计划发布时间的 {@code SCHEDULED} 通知记录。
     */
    public void scanAndTriggerDueNotices() {
        LocalDateTime now = LocalDateTime.now();
        List<ExtNotice> dueNotices = TenantContextHolder.runWithoutTenant(() -> extNoticeMapper.selectPage(
                new Page<>(1, MAX_SCAN_BATCH_SIZE, false),
                Wrappers.<ExtNotice>lambdaQuery()
                        .eq(ExtNotice::getStatus, NoticeStatusEnum.SCHEDULED.getCode())
                        .le(ExtNotice::getPublishTime, now)
                        .orderByAsc(ExtNotice::getPublishTime, ExtNotice::getId)
        ).getRecords());

        if (CollectionUtils.isEmpty(dueNotices)) {
            return;
        }
        for (ExtNotice candidate : dueNotices) {
            try {
                extNoticeManageService.processDueScheduledNotice(candidate);
            } catch (Exception ex) {
                log.warn("定时发布通知触发异常，跳过当前记录 [tenantId={}, noticeId={}]: {}",
                        candidate.getTenantId(), candidate.getId(), ex.getMessage(), ex);
            }
        }
    }
}
