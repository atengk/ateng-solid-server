package io.github.atengk.solid.ext.pay;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.pay.core.lock.PayLockManager;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDefinition;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseResult;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.ext.pay.entity.ExtPayNotifyLog;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayNotifyLogMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.scheduler.PayNotifyLogCleanupScheduler;
import io.github.atengk.solid.ext.pay.scheduler.PayOrderExpireScanScheduler;
import io.github.atengk.solid.ext.pay.service.PayGatewayServiceImpl;
import io.github.atengk.solid.ext.pay.support.ExtPayWebhookEventDescriptor;
import io.github.atengk.solid.ext.pay.support.MockPayChannelExecutor;
import io.github.atengk.solid.ext.pay.support.PayLockSupport;
import io.github.atengk.solid.ext.pay.support.PayNoGenerator;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 支付核心引擎支撑组件（单号/金额校验、MOCK HMAC 签名、Webhook 目录、互斥锁与双调度器）单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class PayCoreEngineUnitTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-17T08:00:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        if (TableInfoHelper.getTableInfo(ExtPayNotifyLog.class) == null) {
            TableInfoHelper.initTableInfo(assistant, ExtPayNotifyLog.class);
        }
        if (TableInfoHelper.getTableInfo(ExtPayOrder.class) == null) {
            TableInfoHelper.initTableInfo(assistant, ExtPayOrder.class);
        }
    }

    @Test
    @DisplayName("金额校验拦截零/负数/超两位小数且单号长度 <= 32")
    void shouldValidateMoneyAndGenerateCompactNos() {
        assertThat(PayNoGenerator.nextPayOrderNo(FIXED_CLOCK)).hasSizeLessThanOrEqualTo(32);
        assertThat(PayNoGenerator.nextRefundNo(FIXED_CLOCK)).hasSizeLessThanOrEqualTo(32);
        assertThat(PayNoGenerator.validatePositiveMoney(new BigDecimal("1.20"))).isEqualByComparingTo("1.20");
        assertThat(PayNoGenerator.validatePositiveMoney(new BigDecimal("1.200"))).isEqualByComparingTo("1.20");

        assertThatThrownBy(() -> PayNoGenerator.validatePositiveMoney(BigDecimal.ZERO))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_AMOUNT_INVALID.getCode());
        assertThatThrownBy(() -> PayNoGenerator.validatePositiveMoney(new BigDecimal("-0.01")))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_AMOUNT_INVALID.getCode());
        assertThatThrownBy(() -> PayNoGenerator.validatePositiveMoney(new BigDecimal("1.234")))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_AMOUNT_INVALID.getCode());
        assertThat(PayNoGenerator.truncateUtf8("中文报文测试123456", 10).getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(10);
    }

    @Test
    @DisplayName("MOCK 执行器 HMAC-SHA256 签名支持 Hex/Base64 校验并拒绝篡改")
    void shouldSignAndVerifyMockNotify() {
        MockPayChannelExecutor executor = new MockPayChannelExecutor(FIXED_CLOCK);
        String secret = "mock-test-secret-0123456789abcdef";
        String ts = "1797494400";
        String body = "{\"eventType\":\"PAYMENT\",\"payOrderNo\":\"PO1\"}";

        String hexSig = executor.signMockNotify(secret, ts, body);
        assertThat(executor.verifyMockNotifySignature(secret, ts, body, hexSig)).isTrue();
        assertThat(executor.verifyMockNotifySignature(secret, ts, body, hexSig.toUpperCase())).isTrue();

        byte[] raw = java.util.HexFormat.of().parseHex(hexSig);
        String b64Sig = Base64.getEncoder().encodeToString(raw);
        assertThat(executor.verifyMockNotifySignature(secret, ts, body, b64Sig)).isTrue();

        assertThat(executor.verifyMockNotifySignature(secret, ts, body + " ", hexSig)).isFalse();
        assertThat(executor.verifyMockNotifySignature(secret, ts, body, "bad-sig")).isFalse();
    }

    @Test
    @DisplayName("ExtPayWebhookEventDescriptor 准确声明三项标准出站事件")
    void shouldDeclareThreeStandardWebhookEvents() {
        ExtPayWebhookEventDescriptor descriptor = new ExtPayWebhookEventDescriptor();
        List<String> eventTypes = descriptor.getEventDefinitions().stream()
                .map(OpenWebhookEventDefinition::eventType)
                .toList();
        assertThat(eventTypes).containsExactly(
                "pay.order.succeeded",
                "pay.order.closed",
                "pay.refund.succeeded"
        );
    }

    @Test
    @DisplayName("互斥锁争抢超时应抛出 126011 PAY_CONCURRENT_LOCK_BUSY")
    @SuppressWarnings("unchecked")
    void shouldThrowLockBusyWhenAcquireTimeout() {
        PayLockManager lockManager = mock(PayLockManager.class);
        when(lockManager.tryLock(any(), any())).thenReturn(false);
        ObjectProvider<PayLockManager> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(lockManager);

        PayLockSupport lockSupport = new PayLockSupport(provider);
        assertThatThrownBy(() -> lockSupport.executeWithLock(
                "extpay:lock:refund:PO_TEST",
                Duration.ofMillis(50),
                Duration.ofSeconds(5),
                () -> "never"
        ))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_CONCURRENT_LOCK_BUSY.getCode());
    }

    @Test
    @DisplayName("通知日志清理在 retentionDays <= 0 时跳过并在 > 0 时分批物理删除")
    @SuppressWarnings("unchecked")
    void shouldSkipOrDeleteExpiredNotifyLogs() {
        ExtPayNotifyLogMapper mapper = mock(ExtPayNotifyLogMapper.class);
        SolidExtPayProperties props = new SolidExtPayProperties();
        props.setEnabled(true);
        props.setNotifyLogRetentionDays(0);

        PayNotifyLogCleanupScheduler scheduler = new PayNotifyLogCleanupScheduler(
                mapper, props, mock(ObjectProvider.class), FIXED_CLOCK);
        assertThat(scheduler.cleanExpiredLogs().deletedLogs()).isZero();
        verify(mapper, never()).deleteByIds(any());

        props.setNotifyLogRetentionDays(90);
        ExtPayNotifyLog expired = new ExtPayNotifyLog();
        expired.setId(101L);
        Page<ExtPayNotifyLog> page = new Page<>(1, 1000, false);
        page.setRecords(List.of(expired));
        when(mapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(mapper.deleteByIds(List.of(101L))).thenReturn(1);

        PayNotifyLogCleanupScheduler.CleanupSummary summary = scheduler.cleanExpiredLogs();
        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.deletedLogs()).isEqualTo(1L);
    }

    @Test
    @DisplayName("超时扫单准确统计“渠道已付补推进 SUCCESS”与“确认未付置 EXPIRED”双分支")
    @SuppressWarnings("unchecked")
    void shouldClassifyPaidAndExpiredDuringScan() {
        ExtPayOrderMapper orderMapper = mock(ExtPayOrderMapper.class);
        PayGatewayServiceImpl gatewayService = mock(PayGatewayServiceImpl.class);
        SolidExtPayProperties props = new SolidExtPayProperties();
        props.setEnabled(true);
        props.setExpireScanEnabled(true);

        ExtPayOrder o1 = new ExtPayOrder();
        o1.setId(1L);
        o1.setTenantId(0L);
        o1.setPayOrderNo("PO_PAID");
        o1.setExpireTime(LocalDateTime.now(FIXED_CLOCK).minusMinutes(10));

        ExtPayOrder o2 = new ExtPayOrder();
        o2.setId(2L);
        o2.setTenantId(0L);
        o2.setPayOrderNo("PO_UNPAID");
        o2.setExpireTime(LocalDateTime.now(FIXED_CLOCK).minusMinutes(20));

        Page<ExtPayOrder> page = new Page<>(1, 200, false);
        page.setRecords(List.of(o1, o2));
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(gatewayService.closeOrderWithTargetState(eq(0L), eq("PO_PAID"), eq(PayOrderState.EXPIRED), any(), eq(false)))
                .thenReturn(new PayOrderCloseResult(true, false, PayOrderState.SUCCESS));
        when(gatewayService.closeOrderWithTargetState(eq(0L), eq("PO_UNPAID"), eq(PayOrderState.EXPIRED), any(), eq(false)))
                .thenReturn(new PayOrderCloseResult(true, true, PayOrderState.EXPIRED));

        PayOrderExpireScanScheduler scheduler = new PayOrderExpireScanScheduler(
                orderMapper, gatewayService, props, mock(ObjectProvider.class), FIXED_CLOCK);
        PayOrderExpireScanScheduler.ExpireScanSummary summary = scheduler.scanExpiredOrders();

        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.scannedCount()).isEqualTo(2);
        assertThat(summary.compensatedPaidCount()).isEqualTo(1);
        assertThat(summary.expiredClosedCount()).isEqualTo(1);
        assertThat(summary.failedCount()).isZero();
    }
}
