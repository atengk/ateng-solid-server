package io.github.atengk.solid.ext.mall;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayClosedEvent;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayMockConfirmResult;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderDetailResult;
import io.github.atengk.solid.common.spi.pay.PayOrderQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderRefundState;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PaySucceededEvent;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderResult;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.listener.MallPayEventListener;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallOrderMockPayRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderPayRequest;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallOrderLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallOrderPayService;
import io.github.atengk.solid.ext.mall.support.InMemoryMallDistributedLock;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallMockPayResultVO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
