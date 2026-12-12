package io.github.atengk.solid.ext.open.platform.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhookLog;
import io.github.atengk.solid.ext.open.platform.enums.OpenWebhookDeliveryStatusEnum;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookLogMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import io.github.atengk.solid.ext.open.platform.service.OpenWebhookDeliveryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.CollectionUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 出站 Webhook 租约式 CAS 后台退避重试回收调度器（每 15 秒扫描一次）。
 * <p>
 * 同时扫描到期的 {@code PENDING_RETRY} 任务与租约 {@code lock_until} 已超时的滞留 {@code RETRYING} 任务，
 * 通过单行原子 SQL CAS 抢占独占租约后执行投递，保障集群多实例防重投且单机宕机可自动接管。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
@RequiredArgsConstructor
public class OpenWebhookRetryScheduler {

    private final ExtOpenWebhookLogMapper webhookLogMapper;
    private final OpenWebhookDeliveryService deliveryService;
    private final SolidExtOpenPlatformProperties properties;
    private final Clock clock;

    /**
     * 定时轮询扫描到期重试与超时租约任务。
     */
    @Scheduled(fixedDelay = 15_000L)
    public void scheduledPoll() {
        pollAndProcessDueRetries();
    }

    /**
     * 跨租户扫描并 CAS 抢占到期重试或宕机超时滞留的投递任务并逐一重投。
     *
     * @return 本轮成功抢占并触发投递的任务条数
     */
    public int pollAndProcessDueRetries() {
        if (!properties.isEnabled()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        long leaseSeconds = Math.max(10L, properties.getWebhook().getRetryLeaseSeconds());
        LocalDateTime leaseUntil = now.plusSeconds(leaseSeconds);
        int batchSize = Math.max(1, properties.getWebhook().getRetryPollBatchSize());

        List<ExtOpenWebhookLog> candidates = TenantContextHolder.runWithoutTenant(() -> {
            Page<ExtOpenWebhookLog> page = webhookLogMapper.selectPage(
                    new Page<>(1, batchSize, false),
                    Wrappers.<ExtOpenWebhookLog>lambdaQuery()
                            .and(q -> q
                                    .nested(p -> p
                                            .eq(ExtOpenWebhookLog::getDeliveryStatus, OpenWebhookDeliveryStatusEnum.PENDING_RETRY.getCode())
                                            .le(ExtOpenWebhookLog::getNextRetryTime, now)
                                    )
                                    .or(r -> r
                                            .eq(ExtOpenWebhookLog::getDeliveryStatus, OpenWebhookDeliveryStatusEnum.RETRYING.getCode())
                                            .lt(ExtOpenWebhookLog::getLockUntil, now)
                                    )
                            )
                            .orderByAsc(ExtOpenWebhookLog::getNextRetryTime)
                            .orderByAsc(ExtOpenWebhookLog::getId)
            );
            return page != null ? page.getRecords() : List.of();
        });
        if (CollectionUtils.isEmpty(candidates)) {
            return 0;
        }

        int claimedCount = 0;
        for (ExtOpenWebhookLog candidate : candidates) {
            if (candidate == null || candidate.getId() == null) {
                continue;
            }
            int affected = TenantContextHolder.runWithoutTenant(
                    () -> webhookLogMapper.claimForRetry(candidate.getId(), now, leaseUntil)
            );
            if (affected != 1) {
                continue;
            }
            claimedCount++;
            try {
                deliveryService.executeClaimedRetry(candidate);
            } catch (Exception ex) {
                log.warn("执行已抢占的 Webhook 退避重试任务失败，等待租约到期后回收: logId={}, eventId={}, error={}",
                        candidate.getId(), candidate.getEventId(), ex.getMessage());
            }
        }
        return claimedCount;
    }
}
