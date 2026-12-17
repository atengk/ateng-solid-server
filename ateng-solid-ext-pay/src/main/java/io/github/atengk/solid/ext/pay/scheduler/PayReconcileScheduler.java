package io.github.atengk.solid.ext.pay.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.service.PayReconcileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * 每日低峰 T-1 自动对账调度器（遍历全部启用态微信/支付宝真实商户执行 {@code CHANNEL_DOWNLOAD}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class PayReconcileScheduler {

    /**
     * Redis 分布式防重入锁键名
     */
    public static final String RECONCILE_LOCK_KEY = "solid:ext:pay:reconcile-lock";

    private static final Duration LOCK_TTL = Duration.ofMinutes(60);

    private final ExtPayMerchantMapper merchantMapper;
    private final PayReconcileService reconcileService;
    private final SolidExtPayProperties properties;
    private final ObjectProvider<PaySchedulerLock> schedulerLockProvider;
    private final Clock clock;

    /**
     * 每日自动对账定时入口（默认凌晨 {@code 02:30} 触发）。
     */
    @Scheduled(cron = "${ateng.solid.ext.pay.reconcile-cron:0 30 2 * * ?}")
    public void scheduledReconcile() {
        runDailyReconcile();
    }

    /**
     * 立即执行一轮 T-1 日全租户启用态真实商户自动对账。
     *
     * @return 单轮执行统计结果
     */
    public ReconcileScanSummary runDailyReconcile() {
        if (!properties.isEnabled() || !properties.isReconcileEnabled()) {
            return new ReconcileScanSummary(0, 0, 0, false);
        }
        PaySchedulerLock lock = schedulerLockProvider != null ? schedulerLockProvider.getIfAvailable() : null;
        String lockToken = UUID.randomUUID().toString();
        if (lock != null && !lock.tryAcquire(RECONCILE_LOCK_KEY, lockToken, LOCK_TTL)) {
            log.debug("未抢占到支付每日对账分布式锁，跳过本轮执行");
            return new ReconcileScanSummary(0, 0, 0, false);
        }
        try {
            String targetBillDate = LocalDate.now(clock).minusDays(1).toString();
            List<ExtPayMerchant> merchants = TenantContextHolder.runWithoutTenant(() ->
                    merchantMapper.selectList(Wrappers.<ExtPayMerchant>lambdaQuery()
                            .select(ExtPayMerchant::getId, ExtPayMerchant::getTenantId,
                                    ExtPayMerchant::getMerchantCode, ExtPayMerchant::getChannelType)
                            .eq(ExtPayMerchant::getStatus, 0)
                            .in(ExtPayMerchant::getChannelType,
                                    PayChannelType.WECHAT_PAY.name(), PayChannelType.ALIPAY.name())
                            .orderByAsc(ExtPayMerchant::getTenantId)
                            .orderByAsc(ExtPayMerchant::getId)));

            int succeeded = 0;
            int failed = 0;
            for (ExtPayMerchant merchant : merchants) {
                try {
                    reconcileService.triggerChannelDownloadForTenantMerchant(
                            merchant.getTenantId(), merchant.getId(), targetBillDate);
                    succeeded++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("自动 T-1 对账失败: tenantId={}, merchantCode={}, billDate={}, error={}",
                            merchant.getTenantId(), merchant.getMerchantCode(), targetBillDate, ex.getMessage());
                }
            }
            if (!merchants.isEmpty()) {
                log.info("支付每日自动 T-1 对账完成 [billDate={}, total={}, succeeded={}, failed={}]",
                        targetBillDate, merchants.size(), succeeded, failed);
            }
            return new ReconcileScanSummary(merchants.size(), succeeded, failed, true);
        } finally {
            if (lock != null) {
                lock.release(RECONCILE_LOCK_KEY, lockToken);
            }
        }
    }

    /**
     * 单轮自动对账执行统计。
     *
     * @param totalMerchants 扫描真实商户数
     * @param succeededCount 成功批次数
     * @param failedCount    失败批次数
     * @param lockAcquired   是否获锁执行
     */
    public record ReconcileScanSummary(
            int totalMerchants,
            int succeededCount,
            int failedCount,
            boolean lockAcquired
    ) {
    }
}
