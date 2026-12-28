package io.github.atengk.solid.ext.pay;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.pay.core.PayTemplate;
import io.github.atengk.boot.pay.core.lock.PayLockManager;
import io.github.atengk.boot.pay.enums.PayTradeType;
import io.github.atengk.boot.pay.model.request.UnifiedPayRequest;
import io.github.atengk.boot.pay.model.response.PayResponse;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDefinition;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseResult;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderCommand;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.entity.ExtPayNotifyLog;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayNotifyLogMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.scheduler.PayNotifyLogCleanupScheduler;
import io.github.atengk.solid.ext.pay.scheduler.PayOrderExpireScanScheduler;
import io.github.atengk.solid.ext.pay.service.PayGatewayServiceImpl;
import io.github.atengk.solid.ext.pay.service.PayTradeSettlementService;
import io.github.atengk.solid.ext.pay.support.ExtPayWebhookEventDescriptor;
import io.github.atengk.solid.ext.pay.support.MockPayChannelExecutor;
import io.github.atengk.solid.ext.pay.support.PayLockSupport;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import io.github.atengk.solid.ext.pay.support.PayNoGenerator;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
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
        if (TableInfoHelper.getTableInfo(ExtPayMerchant.class) == null) {
            TableInfoHelper.initTableInfo(assistant, ExtPayMerchant.class);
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

    @Test
    @DisplayName("统一下单应透传 WECHAT_PAY+APP appPayAppId（JSAPI/H5 与空值不覆写），支付宝用空格日期格式且 H5->PayTradeType.H5")
    @SuppressWarnings("unchecked")
    void shouldRouteAppPayAppIdAlipayTimeExpireAndTradeTypes() {
        ExtPayMerchantMapper merchantMapper = mock(ExtPayMerchantMapper.class);
        ExtPayOrderMapper orderMapper = mock(ExtPayOrderMapper.class);
        ExtPayRefundMapper refundMapper = mock(ExtPayRefundMapper.class);
        PayTemplate payTemplate = mock(PayTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(orderMapper.selectList(any())).thenReturn(List.of());
        doAnswer(inv -> {
            ExtPayOrder inserted = inv.getArgument(0);
            inserted.setId(1L);
            return 1;
        }).when(orderMapper).insert(any(ExtPayOrder.class));

        PayResponse okResp = new PayResponse();
        okResp.setSuccess(true);
        okResp.setPayUrl("https://pay.example.com/ok");
        when(payTemplate.pay(any(UnifiedPayRequest.class))).thenReturn(okResp);

        ObjectProvider<PayTemplate> payTemplateProvider = mock(ObjectProvider.class);
        when(payTemplateProvider.getIfAvailable()).thenReturn(payTemplate);

        SolidExtPayProperties props = new SolidExtPayProperties();
        props.setPublicNotifyBaseUrl("https://pay.example.com");
        PayMerchantCodec codec = new PayMerchantCodec(props);

        PayGatewayServiceImpl gateway = new PayGatewayServiceImpl(
                merchantMapper, orderMapper, refundMapper, codec, new MockPayChannelExecutor(FIXED_CLOCK),
                mock(PayTradeSettlementService.class), new PayLockSupport(mock(ObjectProvider.class)),
                props, new MockEnvironment(), txManager, payTemplateProvider, mock(ObjectProvider.class), FIXED_CLOCK
        );

        String expectedRfc3339 = OffsetDateTime.of(2026, 12, 17, 8, 30, 0, 0, ZoneOffset.UTC)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String expectedAlipayExpire = LocalDateTime.of(2026, 12, 17, 8, 30, 0)
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));

        // 1. WECHAT_PAY + APP 配置 appPayAppId -> 覆写 appId，保持 RFC3339
        when(merchantMapper.selectOne(any())).thenReturn(
                buildMerchant(10L, "wx-dual", PayChannelType.WECHAT_PAY, "wxMain", "wxAppPay"));
        gateway.unifiedPay(new PayUnifiedOrderCommand(
                0L, PayChannelType.WECHAT_PAY, PayTradeScene.APP, null, "MALL_ORDER", "MO_WX_APP",
                "idem-wx-app", "测试商品", null, new BigDecimal("10.00"), "127.0.0.1", null, null, null, null, 30
        ));

        // 2. WECHAT_PAY + APP 留空 appPayAppId -> 不覆写（留 null 由 SDK 回退主 appId）
        when(merchantMapper.selectOne(any())).thenReturn(
                buildMerchant(11L, "wx-single", PayChannelType.WECHAT_PAY, "wxMain", null));
        gateway.unifiedPay(new PayUnifiedOrderCommand(
                0L, PayChannelType.WECHAT_PAY, PayTradeScene.APP, null, "MALL_ORDER", "MO_WX_APP_FALLBACK",
                "idem-wx-app-fb", "测试商品", null, new BigDecimal("10.00"), "127.0.0.1", null, null, null, null, 30
        ));

        // 3. WECHAT_PAY + JSAPI 即使配了 appPayAppId 也绝不覆写
        when(merchantMapper.selectOne(any())).thenReturn(
                buildMerchant(10L, "wx-dual", PayChannelType.WECHAT_PAY, "wxMain", "wxAppPay"));
        gateway.unifiedPay(new PayUnifiedOrderCommand(
                0L, PayChannelType.WECHAT_PAY, PayTradeScene.JSAPI, null, "MALL_ORDER", "MO_WX_JSAPI",
                "idem-wx-jsapi", "测试商品", null, new BigDecimal("10.00"), "127.0.0.1", "openid-1", null, null, null, 30
        ));

        // 4. WECHAT_PAY + H5 不覆写 appId 且 tradeType == H5
        gateway.unifiedPay(new PayUnifiedOrderCommand(
                0L, PayChannelType.WECHAT_PAY, PayTradeScene.H5, null, "MALL_ORDER", "MO_WX_H5",
                "idem-wx-h5", "测试商品", null, new BigDecimal("10.00"), "127.0.0.1", null, null, null, null, 30
        ));

        // 5. ALIPAY + H5 -> PayTradeType.H5 与 yyyy-MM-dd HH:mm:ss
        when(merchantMapper.selectOne(any())).thenReturn(
                buildMerchant(20L, "ali-main", PayChannelType.ALIPAY, "20210001", null));
        gateway.unifiedPay(new PayUnifiedOrderCommand(
                0L, PayChannelType.ALIPAY, PayTradeScene.H5, null, "MALL_ORDER", "MO_ALI_H5",
                "idem-ali-h5", "测试商品", null, new BigDecimal("10.00"), "127.0.0.1", null, null, null, null, 30
        ));

        // 6. ALIPAY + PC_PAGE -> PayTradeType.PAGE 与 yyyy-MM-dd HH:mm:ss
        gateway.unifiedPay(new PayUnifiedOrderCommand(
                0L, PayChannelType.ALIPAY, PayTradeScene.PC_PAGE, null, "MALL_ORDER", "MO_ALI_PAGE",
                "idem-ali-page", "测试商品", null, new BigDecimal("10.00"), "127.0.0.1", null, null, null, null, 30
        ));

        ArgumentCaptor<UnifiedPayRequest> captor = ArgumentCaptor.forClass(UnifiedPayRequest.class);
        verify(payTemplate, org.mockito.Mockito.times(6)).pay(captor.capture());
        List<UnifiedPayRequest> captured = captor.getAllValues();

        assertThat(captured.get(0).getAppId()).isEqualTo("wxAppPay");
        assertThat(captured.get(0).getTradeType()).isEqualTo(PayTradeType.APP);
        assertThat(captured.get(0).getTimeExpire()).isEqualTo(expectedRfc3339);

        assertThat(captured.get(1).getAppId()).isNull();
        assertThat(captured.get(1).getTradeType()).isEqualTo(PayTradeType.APP);

        assertThat(captured.get(2).getAppId()).isNull();
        assertThat(captured.get(2).getTradeType()).isEqualTo(PayTradeType.JSAPI);

        assertThat(captured.get(3).getAppId()).isNull();
        assertThat(captured.get(3).getTradeType()).isEqualTo(PayTradeType.H5);
        assertThat(captured.get(3).getTimeExpire()).isEqualTo(expectedRfc3339);

        assertThat(captured.get(4).getAppId()).isNull();
        assertThat(captured.get(4).getTradeType()).isEqualTo(PayTradeType.H5);
        assertThat(captured.get(4).getTimeExpire()).isEqualTo(expectedAlipayExpire);

        assertThat(captured.get(5).getAppId()).isNull();
        assertThat(captured.get(5).getTradeType()).isEqualTo(PayTradeType.PAGE);
        assertThat(captured.get(5).getTimeExpire()).isEqualTo(expectedAlipayExpire);
    }

    @Test
    @DisplayName("listAvailableChannels 应按 [WECHAT_PAY, ALIPAY, MOCK] 固定顺序去重并在 prod 自动剔除 MOCK")
    @SuppressWarnings("unchecked")
    void shouldOrderDeduplicateAndFilterMockInProdForAvailableChannels() {
        ExtPayMerchantMapper merchantMapper = mock(ExtPayMerchantMapper.class);
        SolidExtPayProperties props = new SolidExtPayProperties();
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        PayGatewayServiceImpl devGateway = new PayGatewayServiceImpl(
                merchantMapper, mock(ExtPayOrderMapper.class), mock(ExtPayRefundMapper.class),
                new PayMerchantCodec(props), new MockPayChannelExecutor(FIXED_CLOCK),
                mock(PayTradeSettlementService.class), new PayLockSupport(mock(ObjectProvider.class)),
                props, devEnv, mock(PlatformTransactionManager.class), mock(ObjectProvider.class),
                mock(ObjectProvider.class), FIXED_CLOCK
        );

        when(merchantMapper.selectList(any())).thenReturn(List.of(
                buildMerchant(1L, "m-mock", PayChannelType.MOCK, null, null),
                buildMerchant(2L, "m-ali", PayChannelType.ALIPAY, "20210001", null),
                buildMerchant(3L, "m-wx-1", PayChannelType.WECHAT_PAY, "wx1", null),
                buildMerchant(4L, "m-wx-2", PayChannelType.WECHAT_PAY, "wx2", null)
        ));
        assertThat(devGateway.listAvailableChannels(0L))
                .containsExactly(PayChannelType.WECHAT_PAY, PayChannelType.ALIPAY, PayChannelType.MOCK);

        // 显式指定 merchantCode 命中 / 未命中（停用或不存在）
        when(merchantMapper.selectOne(any())).thenReturn(
                buildMerchant(2L, "m-ali", PayChannelType.ALIPAY, "20210001", null));
        assertThat(devGateway.listAvailableChannels(0L, "m-ali"))
                .containsExactly(PayChannelType.ALIPAY);
        when(merchantMapper.selectOne(any())).thenReturn(null);
        assertThat(devGateway.listAvailableChannels(0L, "disabled-or-missing")).isEmpty();

        // prod 环境默认剔除 MOCK
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        props.setAllowMockInProd(false);
        PayGatewayServiceImpl prodGateway = new PayGatewayServiceImpl(
                merchantMapper, mock(ExtPayOrderMapper.class), mock(ExtPayRefundMapper.class),
                new PayMerchantCodec(props), new MockPayChannelExecutor(FIXED_CLOCK),
                mock(PayTradeSettlementService.class), new PayLockSupport(mock(ObjectProvider.class)),
                props, prodEnv, mock(PlatformTransactionManager.class), mock(ObjectProvider.class),
                mock(ObjectProvider.class), FIXED_CLOCK
        );
        assertThat(prodGateway.listAvailableChannels(0L))
                .containsExactly(PayChannelType.WECHAT_PAY, PayChannelType.ALIPAY);
        when(merchantMapper.selectOne(any())).thenReturn(
                buildMerchant(1L, "m-mock", PayChannelType.MOCK, null, null));
        assertThat(prodGateway.listAvailableChannels(0L, "m-mock")).isEmpty();

        // prod 环境显式放行 allowMockInProd 时保留 MOCK
        props.setAllowMockInProd(true);
        assertThat(prodGateway.listAvailableChannels(0L))
                .containsExactly(PayChannelType.WECHAT_PAY, PayChannelType.ALIPAY, PayChannelType.MOCK);
        assertThat(prodGateway.listAvailableChannels(0L, "m-mock"))
                .containsExactly(PayChannelType.MOCK);
    }

    private static ExtPayMerchant buildMerchant(
            Long id,
            String merchantCode,
            PayChannelType channelType,
            String appId,
            String appPayAppId
    ) {
        PayMerchantPublicConfig pub = new PayMerchantPublicConfig();
        pub.setAppId(appId);
        pub.setAppPayAppId(appPayAppId);
        pub.setDefaultExpireMinutes(30);

        ExtPayMerchant merchant = new ExtPayMerchant();
        merchant.setId(id);
        merchant.setTenantId(0L);
        merchant.setMerchantCode(merchantCode);
        merchant.setChannelType(channelType.name());
        merchant.setAppId(appId);
        merchant.setNotifyToken("abcdefghijklmnopqrstuvwx");
        merchant.setPublicConfigJson(new PayMerchantCodec(new SolidExtPayProperties()).encodePublic(pub));
        merchant.setIsDefault(1);
        merchant.setStatus(0);
        return merchant;
    }
}
