package io.github.atengk.solid.ext.mall;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.member.MemberDeletionBlockResult;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayClosedEvent;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayMockConfirmResult;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseResult;
import io.github.atengk.solid.common.spi.pay.PayOrderDetailResult;
import io.github.atengk.solid.common.spi.pay.PayOrderQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderRefundState;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PaySucceededEvent;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderCommand;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderResult;
import io.github.atengk.solid.ext.mall.entity.ExtMallAddress;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.guard.MallMemberAccountDeletionGuard;
import io.github.atengk.solid.ext.mall.listener.MallPayEventListener;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAddressMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCartItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallOrderCreateRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderMockPayRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderPageQuery;
import io.github.atengk.solid.ext.mall.request.MallOrderPayRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderPreviewRequest;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallOrderLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallOrderPayService;
import io.github.atengk.solid.ext.mall.service.MallOrderService;
import io.github.atengk.solid.ext.mall.support.InMemoryMallDistributedLock;
import io.github.atengk.solid.ext.mall.support.InMemoryMallOrderTokenStore;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallMockPayResultVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderPreviewVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderVO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 支付能力降级、微信 JSAPI {@code openId} 提取、{@code mock-pay} 双熔断、先查后关防 {@code 126010}
 * 与 {@link MallPayEventListener} 独立新事务幂等监听测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class MallPaymentAndEventLifecycleTest {

    @BeforeAll
    static void initMybatisTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, ExtMallOrder.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallOrderItem.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallSku.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallSpu.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallAfterSale.class);
    }

    @Test
    @DisplayName("ext-pay 不可用返回 128027，WECHAT_PAY+JSAPI 缺 openId 返回 128028，mock-pay 生产/关闭熔断返回 128029")
    void shouldGuardPayUnavailableOpenIdAndMockFuse() {
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);

        PayGatewayService unavailableGateway = mock(PayGatewayService.class);
        when(unavailableGateway.isAvailable()).thenReturn(false);

        SolidExtMallProperties props = new SolidExtMallProperties();
        MallOrderLifecycleService unavailableLifecycle = new MallOrderLifecycleService(
                orderMapper, itemMapper, skuMapper, spuMapper, singleProvider(unavailableGateway),
                new MallLockSupport(new InMemoryMallDistributedLock()), props, new MockEnvironment(), null
        );
        MallOrderPayService unavailablePayService = new MallOrderPayService(
                orderMapper, itemMapper, singleTenantGuard(), new MallLockSupport(new InMemoryMallDistributedLock()),
                unavailableLifecycle, emptyProvider(), props
        );
        assertThatThrownBy(() -> unavailablePayService.initiatePay(
                0L, 1L, "MO1", new MallOrderPayRequest("WECHAT_PAY", "JSAPI", null, null), null, "127.0.0.1"
        )).isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.PAY_SERVICE_UNAVAILABLE.getCode());

        // 支付可用但 JSAPI 缺微信身份 -> 128028
        PayGatewayService availableGateway = mock(PayGatewayService.class);
        when(availableGateway.isAvailable()).thenReturn(true);
        RemoteMemberService memberService = mock(RemoteMemberService.class);
        when(memberService.findMemberOpenId(any(), any(), any(), any())).thenReturn(null);
        when(memberService.listMemberIdentities(any(), any())).thenReturn(List.of());

        MockEnvironment prodEnv = new MockEnvironment().withProperty("dummy", "1");
        prodEnv.setActiveProfiles("prod");
        props.setMockPayEnabled(true);
        props.setAllowMockInProd(false);

        MallOrderLifecycleService prodLifecycle = new MallOrderLifecycleService(
                orderMapper, itemMapper, skuMapper, spuMapper, singleProvider(availableGateway),
                new MallLockSupport(new InMemoryMallDistributedLock()), props, prodEnv, null
        );
        MallOrderPayService prodPayService = new MallOrderPayService(
                orderMapper, itemMapper, singleTenantGuard(), new MallLockSupport(new InMemoryMallDistributedLock()),
                prodLifecycle, singleProvider(memberService), props
        );
        assertThatThrownBy(() -> prodPayService.initiatePay(
                0L, 1L, "MO1", new MallOrderPayRequest("WECHAT_PAY", "JSAPI", "wx123", null), null, "127.0.0.1"
        )).isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.PAY_OPENID_REQUIRED.getCode());

        // prod 环境即使 mockPayEnabled=true 仍熔断 -> 128029
        assertThatThrownBy(() -> prodPayService.confirmMockPay(
                0L, 1L, "MO1", new MallOrderMockPayRequest("test"), "127.0.0.1"
        )).isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.MOCK_PAY_DISABLED.getCode());
    }

    @Test
    @DisplayName("非生产开启 mock-pay 应穿透调用 confirmMockPayment")
    void shouldInvokeConfirmMockPaymentInNonProd() {
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        PayGatewayService gateway = mock(PayGatewayService.class);
        when(gateway.isAvailable()).thenReturn(true);
        when(gateway.unifiedPay(any())).thenReturn(new PayUnifiedOrderResult(
                true, "PO999", PayChannelType.MOCK, PayTradeScene.H5, "M_DEF", PayOrderState.WAITING,
                new BigDecimal("59.00"), null, "https://pay.local/mock", null, null, null, null, null,
                LocalDateTime.now().plusMinutes(30)
        ));
        when(gateway.confirmMockPayment(any())).thenReturn(
                new PayMockConfirmResult(true, true, PayOrderState.SUCCESS, "ok")
        );

        ExtMallOrder order = new ExtMallOrder();
        order.setId(1L);
        order.setTenantId(0L);
        order.setOrderNo("MO100");
        order.setMemberId(9L);
        order.setStatus("PENDING_PAY");
        order.setPayAmount(new BigDecimal("59.00"));
        order.setExpireTime(LocalDateTime.now().plusMinutes(20));
        when(orderMapper.selectOne(any())).thenReturn(order);

        SolidExtMallProperties props = new SolidExtMallProperties();
        props.setMockPayEnabled(true);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        MallOrderLifecycleService lifecycle = new MallOrderLifecycleService(
                orderMapper, itemMapper, skuMapper, spuMapper, singleProvider(gateway),
                new MallLockSupport(new InMemoryMallDistributedLock()), props, devEnv, null
        );
        MallOrderPayService payService = new MallOrderPayService(
                orderMapper, itemMapper, singleTenantGuard(), new MallLockSupport(new InMemoryMallDistributedLock()),
                lifecycle, emptyProvider(), props
        );
        MallMockPayResultVO vo = payService.confirmMockPay(
                0L, 9L, "MO100", new MallOrderMockPayRequest("沙箱体验"), "127.0.0.1"
        );
        assertThat(vo.isConfirmed()).isTrue();
        assertThat(vo.getPayOrderNo()).isEqualTo("PO999");
        assertThat(vo.getPayStatus()).isEqualTo(PayOrderState.SUCCESS);
        verify(gateway).confirmMockPayment(any());
    }

    @Test
    @DisplayName("先查后关遇并发 126010 二次回查为 SUCCESS 时应补单推进 PENDING_SHIP 且不关单回库")
    void shouldHandleCloseRace126010WithRecheck() {
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        PayGatewayService gateway = mock(PayGatewayService.class);
        when(gateway.isAvailable()).thenReturn(true);

        ExtMallOrder order = new ExtMallOrder();
        order.setId(2L);
        order.setTenantId(0L);
        order.setOrderNo("MO200");
        order.setStatus("PENDING_PAY");
        order.setPayOrderNo("PO200");
        order.setExpireTime(LocalDateTime.now().minusMinutes(1));
        when(orderMapper.selectOne(any())).thenReturn(order);
        when(orderMapper.update(eq(null), any())).thenReturn(1);

        PayOrderDetailResult waiting = new PayOrderDetailResult(
                true, "PO200", "MALL_ORDER", "MO200", PayChannelType.MOCK, PayTradeScene.H5, "M",
                PayOrderState.WAITING, PayOrderRefundState.NONE, new BigDecimal("10.00"), BigDecimal.ZERO,
                BigDecimal.ZERO, null, null, null, LocalDateTime.now(), null
        );
        PayOrderDetailResult paid = new PayOrderDetailResult(
                true, "PO200", "MALL_ORDER", "MO200", PayChannelType.MOCK, PayTradeScene.H5, "M",
                PayOrderState.SUCCESS, PayOrderRefundState.NONE, new BigDecimal("10.00"), new BigDecimal("10.00"),
                BigDecimal.ZERO, "TX200", null, LocalDateTime.now(), LocalDateTime.now(), null
        );
        when(gateway.queryOrder(any(PayOrderQueryCommand.class))).thenReturn(waiting, paid);
        when(gateway.closeOrder(any(PayOrderCloseCommand.class)))
                .thenThrow(new BusinessException(MallOrderLifecycleService.PAY_STATE_NOT_ALLOWED_CODE, "state changed"));

        MallOrderLifecycleService lifecycle = new MallOrderLifecycleService(
                orderMapper, itemMapper, skuMapper, spuMapper, singleProvider(gateway),
                new MallLockSupport(new InMemoryMallDistributedLock()), new SolidExtMallProperties(), new MockEnvironment(), null
        );
        boolean closed = lifecycle.closePendingOrderWithQueryFirst(0L, "MO200", "超时关闭", false);
        assertThat(closed).isFalse();
        verify(skuMapper, never()).restoreStockAtomically(any(), any(), eq(1));
    }

    @Test
    @DisplayName("MallPayEventListener 必须声明 REQUIRES_NEW，迟到支付仅标 pay_anomaly=1 零自动退款，PayClosedEvent 防误关单")
    void shouldHandlePayEventsWithRequiresNewAndAnomalyGuard() throws Exception {
        Method succeededMethod = MallPayEventListener.class.getMethod("onPaySucceeded", PaySucceededEvent.class);
        Method closedMethod = MallPayEventListener.class.getMethod("onPayClosed", PayClosedEvent.class);
        assertThat(succeededMethod.getAnnotation(Transactional.class).propagation())
                .isEqualTo(Propagation.REQUIRES_NEW);
        assertThat(closedMethod.getAnnotation(Transactional.class).propagation())
                .isEqualTo(Propagation.REQUIRES_NEW);

        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        PayGatewayService gateway = mock(PayGatewayService.class);

        MallOrderLifecycleService lifecycle = new MallOrderLifecycleService(
                orderMapper, itemMapper, skuMapper, spuMapper, singleProvider(gateway),
                new MallLockSupport(new InMemoryMallDistributedLock()), new SolidExtMallProperties(), new MockEnvironment(), null
        );
        MallPayEventListener listener = new MallPayEventListener(lifecycle, mock(MallAfterSaleLifecycleService.class));

        // 已 CLOSED 收到迟到支付 -> 仅置 pay_anomaly=1，绝不调 refund
        ExtMallOrder closedOrder = new ExtMallOrder();
        closedOrder.setId(3L);
        closedOrder.setTenantId(0L);
        closedOrder.setOrderNo("MO300");
        closedOrder.setStatus("CLOSED");
        when(orderMapper.selectOne(any())).thenReturn(closedOrder);

        listener.onPaySucceeded(PaySucceededEvent.builder()
                .tenantId(0L)
                .bizType("MALL_ORDER")
                .bizOrderNo("MO300")
                .payOrderNo("PO300")
                .channel(PayChannelType.MOCK)
                .payTime(LocalDateTime.now())
                .build());
        verify(orderMapper).update(eq(null), any());
        verify(gateway, never()).refund(any());

        // PayClosedEvent 非当前 payOrderNo 不误关单
        ExtMallOrder pendingOrder = new ExtMallOrder();
        pendingOrder.setId(4L);
        pendingOrder.setTenantId(0L);
        pendingOrder.setOrderNo("MO400");
        pendingOrder.setStatus("PENDING_PAY");
        pendingOrder.setPayOrderNo("PO-CURRENT");
        pendingOrder.setExpireTime(LocalDateTime.now().minusMinutes(5));
        when(orderMapper.selectOne(any())).thenReturn(pendingOrder);

        listener.onPayClosed(PayClosedEvent.builder()
                .tenantId(0L)
                .bizType("MALL_ORDER")
                .bizOrderNo("MO400")
                .payOrderNo("PO-STALE")
                .closeStatus(PayOrderState.EXPIRED)
                .closeTime(LocalDateTime.now())
                .build());
        verify(skuMapper, never()).restoreStockAtomically(any(), any(), any(Integer.class));
    }

    @Test
    @DisplayName("同渠道跨 tradeScene 切换应先查后关重建，已关闭旧单同渠道重拉自愈，一致且 WAITING 幂等复用")
    void shouldCloseAndRebuildOnSceneSwitchOrClosedOrderAndReuseMatchingWaitingOrder() {
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        PayGatewayService gateway = mock(PayGatewayService.class);
        when(gateway.isAvailable()).thenReturn(true);
        when(gateway.closeOrder(any(PayOrderCloseCommand.class)))
                .thenReturn(new PayOrderCloseResult(true, true, PayOrderState.CLOSED));
        when(gateway.unifiedPay(any(PayUnifiedOrderCommand.class))).thenAnswer(inv -> {
            PayUnifiedOrderCommand cmd = inv.getArgument(0);
            return new PayUnifiedOrderResult(
                    true, "PO_NEW_" + cmd.tradeScene().name(), cmd.channel(), cmd.tradeScene(), "M",
                    PayOrderState.WAITING, cmd.amount(), null, null, null, null, null, null, null,
                    LocalDateTime.now().plusMinutes(30)
            );
        });

        ExtMallOrder order = new ExtMallOrder();
        order.setId(5L);
        order.setTenantId(0L);
        order.setOrderNo("MO500");
        order.setMemberId(10L);
        order.setStatus("PENDING_PAY");
        order.setPayOrderNo("PO_OLD_JSAPI");
        order.setPayChannel("WECHAT_PAY");
        order.setPayAmount(new BigDecimal("88.00"));
        order.setExpireTime(LocalDateTime.now().plusMinutes(20));
        when(orderMapper.selectOne(any())).thenReturn(order);

        PayOrderDetailResult waitingJsapi = new PayOrderDetailResult(
                true, "PO_OLD_JSAPI", "MALL_ORDER", "MO500", PayChannelType.WECHAT_PAY, PayTradeScene.JSAPI, "M",
                PayOrderState.WAITING, PayOrderRefundState.NONE, new BigDecimal("88.00"), BigDecimal.ZERO,
                BigDecimal.ZERO, null, null, null, LocalDateTime.now().plusMinutes(20), null
        );
        when(gateway.queryOrder(eq(new PayOrderQueryCommand(0L, "PO_OLD_JSAPI", false))))
                .thenReturn(waitingJsapi);
        when(gateway.queryOrder(eq(new PayOrderQueryCommand(0L, "PO_OLD_JSAPI", true))))
                .thenReturn(waitingJsapi);

        SolidExtMallProperties props = new SolidExtMallProperties();
        MallOrderLifecycleService lifecycle = new MallOrderLifecycleService(
                orderMapper, itemMapper, skuMapper, spuMapper, singleProvider(gateway),
                new MallLockSupport(new InMemoryMallDistributedLock()), props, new MockEnvironment(), null
        );
        MallOrderPayService payService = new MallOrderPayService(
                orderMapper, itemMapper, singleTenantGuard(), new MallLockSupport(new InMemoryMallDistributedLock()),
                lifecycle, emptyProvider(), props
        );

        // 1. WECHAT_PAY:JSAPI 切换 WECHAT_PAY:APP -> 本地只读查单 + 先查后关旧单 + 新幂等键重建
        payService.initiatePay(0L, 10L, "MO500", new MallOrderPayRequest("WECHAT_PAY", "APP", null, null), null, "127.0.0.1");
        verify(gateway).queryOrder(new PayOrderQueryCommand(0L, "PO_OLD_JSAPI", false));
        verify(gateway).queryOrder(new PayOrderQueryCommand(0L, "PO_OLD_JSAPI", true));
        verify(gateway).closeOrder(new PayOrderCloseCommand(0L, "PO_OLD_JSAPI", "买家切换支付场景"));

        ArgumentCaptor<PayUnifiedOrderCommand> cmdCaptor = ArgumentCaptor.forClass(PayUnifiedOrderCommand.class);
        verify(gateway).unifiedPay(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().tradeScene()).isEqualTo(PayTradeScene.APP);
        assertThat(cmdCaptor.getValue().idempotencyKey()).startsWith("MO500:WECHAT_PAY:APP:");

        // 2. 旧单已 CLOSED，同渠道同场景重拉 -> 不调 closeOrder，新幂等键自愈重建
        order.setPayOrderNo("PO_CLOSED_JSAPI");
        PayOrderDetailResult closedJsapi = new PayOrderDetailResult(
                true, "PO_CLOSED_JSAPI", "MALL_ORDER", "MO500", PayChannelType.WECHAT_PAY, PayTradeScene.JSAPI, "M",
                PayOrderState.CLOSED, PayOrderRefundState.NONE, new BigDecimal("88.00"), BigDecimal.ZERO,
                BigDecimal.ZERO, null, null, null, LocalDateTime.now().plusMinutes(20), LocalDateTime.now()
        );
        when(gateway.queryOrder(eq(new PayOrderQueryCommand(0L, "PO_CLOSED_JSAPI", false))))
                .thenReturn(closedJsapi);
        when(gateway.queryOrder(eq(new PayOrderQueryCommand(0L, "PO_CLOSED_JSAPI", true))))
                .thenReturn(closedJsapi);
        RemoteMemberService memberService = mock(RemoteMemberService.class);
        when(memberService.findMemberOpenId(any(), any(), any(), any())).thenReturn("openid-wx-1");
        MallOrderPayService jsapiPayService = new MallOrderPayService(
                orderMapper, itemMapper, singleTenantGuard(), new MallLockSupport(new InMemoryMallDistributedLock()),
                lifecycle, singleProvider(memberService), props
        );
        jsapiPayService.initiatePay(
                0L, 10L, "MO500", new MallOrderPayRequest("WECHAT_PAY", "JSAPI", "wx123", null), null, "127.0.0.1"
        );
        verify(gateway, never()).closeOrder(argThat(cmd -> cmd != null && "PO_CLOSED_JSAPI".equals(cmd.payOrderNo())));

        // 3. (WECHAT_PAY, JSAPI) 一致且仍为 WAITING -> 仅本地只读查单，零渠道同步与关单，复用确定性幂等键
        order.setPayOrderNo("PO_REUSE_JSAPI");
        PayOrderDetailResult reuseJsapi = new PayOrderDetailResult(
                true, "PO_REUSE_JSAPI", "MALL_ORDER", "MO500", PayChannelType.WECHAT_PAY, PayTradeScene.JSAPI, "M",
                PayOrderState.WAITING, PayOrderRefundState.NONE, new BigDecimal("88.00"), BigDecimal.ZERO,
                BigDecimal.ZERO, null, null, null, LocalDateTime.now().plusMinutes(20), null
        );
        when(gateway.queryOrder(eq(new PayOrderQueryCommand(0L, "PO_REUSE_JSAPI", false))))
                .thenReturn(reuseJsapi);
        jsapiPayService.initiatePay(
                0L, 10L, "MO500", new MallOrderPayRequest("WECHAT_PAY", "JSAPI", "wx123", null), null, "127.0.0.1"
        );
        verify(gateway, never()).queryOrder(new PayOrderQueryCommand(0L, "PO_REUSE_JSAPI", true));
        verify(gateway, never()).closeOrder(argThat(cmd -> cmd != null && "PO_REUSE_JSAPI".equals(cmd.payOrderNo())));

        verify(gateway, org.mockito.Mockito.times(3)).unifiedPay(cmdCaptor.capture());
        List<PayUnifiedOrderCommand> allCmds = cmdCaptor.getAllValues();
        assertThat(allCmds.get(allCmds.size() - 2).idempotencyKey()).startsWith("MO500:WECHAT_PAY:JSAPI:");
        assertThat(allCmds.get(allCmds.size() - 1).idempotencyKey()).isEqualTo("MO500:WECHAT_PAY:JSAPI");
    }

    @Test
    @DisplayName("MallOrderPreviewVO 与 MallOrderVO 应正确透出可用支付渠道列表并在无网关时返回空列表")
    @SuppressWarnings("unchecked")
    void shouldExposeAvailablePayChannelsOnPreviewAndOrderViews() {
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper orderItemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallCartItemMapper cartMapper = mock(ExtMallCartItemMapper.class);
        ExtMallAddressMapper addressMapper = mock(ExtMallAddressMapper.class);
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);

        ExtMallSpu spu = new ExtMallSpu();
        spu.setId(10L);
        spu.setTenantId(0L);
        spu.setSpuName("茶杯");
        spu.setCoverUrl("public/0/mall/cup.png");
        spu.setSaleStatus("ON_SALE");
        ExtMallSku sku = new ExtMallSku();
        sku.setId(101L);
        sku.setTenantId(0L);
        sku.setSpuId(10L);
        sku.setSpecLabel("标准");
        sku.setPrice(new BigDecimal("39.00"));
        sku.setStock(20);
        sku.setStatus(0);
        ExtMallAddress address = new ExtMallAddress();
        address.setId(1L);
        address.setReceiverName("张三");
        address.setReceiverPhone("13800138000");
        address.setProvinceName("广东省");
        address.setCityName("深圳市");
        address.setDistrictName("南山区");
        address.setDetailAddress("科苑路 1 号");

        when(spuMapper.selectOne(any())).thenReturn(spu);
        when(skuMapper.selectOne(any())).thenReturn(sku);
        when(addressMapper.selectOne(any())).thenReturn(address);
        when(skuMapper.deductStockAtomically(anyLong(), anyLong(), anyInt())).thenReturn(1);

        ExtMallOrder savedOrder = new ExtMallOrder();
        savedOrder.setId(8L);
        savedOrder.setTenantId(0L);
        savedOrder.setOrderNo("MO800");
        savedOrder.setMemberId(10L);
        savedOrder.setStatus("PENDING_PAY");
        savedOrder.setExpireTime(LocalDateTime.now().plusMinutes(30));
        when(orderMapper.selectOne(any())).thenReturn(savedOrder);
        Page<ExtMallOrder> orderPage = new Page<>(1, 10, 1);
        orderPage.setRecords(List.of(savedOrder));
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(orderPage);

        SolidExtMallProperties props = new SolidExtMallProperties();
        props.setPayMerchantCode("m-main");
        PayGatewayService gateway = mock(PayGatewayService.class);
        when(gateway.isAvailable()).thenReturn(true);
        when(gateway.listAvailableChannels(0L, "m-main"))
                .thenReturn(List.of(PayChannelType.WECHAT_PAY, PayChannelType.ALIPAY));

        MallMediaUrlResolver mediaUrlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), props);
        MallOrderLifecycleService lifecycle = new MallOrderLifecycleService(
                orderMapper, orderItemMapper, skuMapper, spuMapper, singleProvider(gateway),
                new MallLockSupport(new InMemoryMallDistributedLock()), props, new MockEnvironment(), null
        );
        MallOrderService orderService = new MallOrderService(
                orderMapper, orderItemMapper, spuMapper, skuMapper, cartMapper, addressMapper, afterSaleMapper,
                singleTenantGuard(), mediaUrlResolver, new InMemoryMallOrderTokenStore(), lifecycle, props, null
        );

        MallOrderPreviewRequest previewReq = new MallOrderPreviewRequest();
        previewReq.setSource("DIRECT_BUY");
        previewReq.setSkuId(101L);
        previewReq.setQty(1);
        MallOrderPreviewVO preview = orderService.previewOrder(0L, 10L, previewReq);
        assertThat(preview.getAvailablePayChannels()).containsExactly("WECHAT_PAY", "ALIPAY");

        MallOrderCreateRequest createReq = new MallOrderCreateRequest();
        createReq.setSource("DIRECT_BUY");
        createReq.setSkuId(101L);
        createReq.setQty(1);
        createReq.setAddressId(1L);
        MallOrderVO created = orderService.createOrder(0L, 10L, createReq);
        assertThat(created.getAvailablePayChannels()).containsExactly("WECHAT_PAY", "ALIPAY");

        assertThat(orderService.getMemberOrderDetail(0L, 10L, "MO800").getAvailablePayChannels())
                .containsExactly("WECHAT_PAY", "ALIPAY");
        assertThat(orderService.pageMemberOrders(0L, 10L, new MallOrderPageQuery()).getRecords().get(0)
                .getAvailablePayChannels()).containsExactly("WECHAT_PAY", "ALIPAY");

        // 支付网关不可用时统一返回空列表 []
        MallOrderLifecycleService emptyLifecycle = new MallOrderLifecycleService(
                orderMapper, orderItemMapper, skuMapper, spuMapper, emptyProvider(),
                new MallLockSupport(new InMemoryMallDistributedLock()), props, new MockEnvironment(), null
        );
        MallOrderService emptyOrderService = new MallOrderService(
                orderMapper, orderItemMapper, spuMapper, skuMapper, cartMapper, addressMapper, afterSaleMapper,
                singleTenantGuard(), mediaUrlResolver, new InMemoryMallOrderTokenStore(), emptyLifecycle, props, null
        );
        assertThat(emptyOrderService.previewOrder(0L, 10L, previewReq).getAvailablePayChannels()).isEmpty();
        assertThat(emptyOrderService.getMemberOrderDetail(0L, 10L, "MO800").getAvailablePayChannels()).isEmpty();
    }

    @Test
    @DisplayName("MallMemberAccountDeletionGuard 应准确阻断未完结订单与进行中售后，全部终态或空参数放行")
    void shouldBlockMemberDeletionForActiveOrdersAndAfterSales() {
        assertThat(MallOrderStatus.ACTIVE_STATUSES)
                .containsExactlyInAnyOrder("PENDING_PAY", "PENDING_SHIP", "SHIPPED");
        assertThat(MallAfterSaleStatus.ACTIVE_STATUSES)
                .containsExactlyInAnyOrder("APPLIED", "APPROVED", "REFUNDING");

        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);
        MallMemberAccountDeletionGuard guard = new MallMemberAccountDeletionGuard(orderMapper, afterSaleMapper);

        // 空参数安全放行
        assertThat(guard.checkCanDelete(null, 1L).blocked()).isFalse();
        assertThat(guard.checkCanDelete(0L, null).blocked()).isFalse();

        // 存在未完结订单 -> 阻断并返回订单专属文案（短路不查售后）
        when(orderMapper.selectCount(any())).thenReturn(1L);
        MemberDeletionBlockResult orderBlocked = guard.checkCanDelete(0L, 100L);
        assertThat(orderBlocked.blocked()).isTrue();
        assertThat(orderBlocked.reason()).isEqualTo(MallMemberAccountDeletionGuard.ACTIVE_ORDER_BLOCK_REASON);
        verify(afterSaleMapper, never()).selectCount(any());

        // 无未完结订单但存在进行中售后 -> 阻断并返回售后专属文案
        when(orderMapper.selectCount(any())).thenReturn(0L);
        when(afterSaleMapper.selectCount(any())).thenReturn(2L);
        MemberDeletionBlockResult afterSaleBlocked = guard.checkCanDelete(0L, 100L);
        assertThat(afterSaleBlocked.blocked()).isTrue();
        assertThat(afterSaleBlocked.reason()).isEqualTo(MallMemberAccountDeletionGuard.ACTIVE_AFTER_SALE_BLOCK_REASON);

        // 全部终态或无单据 -> 放行
        when(orderMapper.selectCount(any())).thenReturn(0L);
        when(afterSaleMapper.selectCount(any())).thenReturn(0L);
        MemberDeletionBlockResult allowed = guard.checkCanDelete(0L, 100L);
        assertThat(allowed.blocked()).isFalse();
        assertThat(allowed.reason()).isNull();
    }

    private static MallTenantGuardSupport singleTenantGuard() {
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(false);
        return new MallTenantGuardSupport(singleProvider(tenantProps), emptyProvider(), emptyProvider());
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> singleProvider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }
}
