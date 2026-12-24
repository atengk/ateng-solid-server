package io.github.atengk.solid.ext.mall;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayRefundCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundResult;
import io.github.atengk.solid.common.spi.pay.PayRefundState;
import io.github.atengk.solid.common.spi.pay.PayRefundedEvent;
import io.github.atengk.solid.ext.mall.controller.MallAfterSaleAdminController;
import io.github.atengk.solid.ext.mall.controller.MallAfterSaleController;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.listener.MallPayEventListener;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleApplyRequest;
import io.github.atengk.solid.ext.mall.scheduler.MallOrderMaintenanceScheduler;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleService;
import io.github.atengk.solid.ext.mall.service.MallOrderLifecycleService;
import io.github.atengk.solid.ext.mall.support.InMemoryMallDistributedLock;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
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
 * 整单售后双模式差异回库、窗口期与凭证防穿越、{@link PayRefundedEvent} 独立新事务、
 * 可拨动 {@link Clock} 三合一扫表调度器与售后控制器注解守卫测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class MallAfterSaleAndSchedulerUnitTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @BeforeAll
    static void initMybatisTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, ExtMallAfterSale.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallOrder.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallOrderItem.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallSku.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallSpu.class);
    }

    @Test
    @DisplayName("REFUND_ONLY 退款成功应回补库存并扣销量；RETURN_REFUND 严禁自动回补库存但仍须扣销量")
    void shouldRestoreStockOnlyForRefundOnlyAndDecrementSalesForBoth() {
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);

        MallAfterSaleLifecycleService lifecycle = new MallAfterSaleLifecycleService(
                afterSaleMapper, orderMapper, itemMapper, skuMapper, spuMapper, emptyProvider(), null
        );

        ExtMallOrderItem item = new ExtMallOrderItem();
        item.setSpuId(10L);
        item.setSkuId(20L);
        item.setQty(2);
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        when(afterSaleMapper.update(eq(null), any())).thenReturn(1);

        // 1. REFUND_ONLY -> 回补库存 + 扣销量
        ExtMallAfterSale refundOnly = new ExtMallAfterSale();
        refundOnly.setId(1L);
        refundOnly.setTenantId(0L);
        refundOnly.setOrderId(100L);
        refundOnly.setOrderNo("MO100");
        refundOnly.setAfterSaleType("REFUND_ONLY");
        refundOnly.setStatus("REFUNDING");
        refundOnly.setPayRefundNo("RF1");
        when(afterSaleMapper.selectOne(any())).thenReturn(refundOnly);

        lifecycle.completeRefundIdempotent(0L, "MO100", "RF1", LocalDateTime.now());
        verify(skuMapper).restoreStockAtomically(0L, 20L, 2);
        verify(skuMapper).decrementSoldCount(0L, 20L, 2);
        verify(spuMapper).decrementSalesCount(0L, 10L, 2);

        // 2. RETURN_REFUND -> 严禁回补库存，仍须扣销量
        ExtMallSkuMapper skuMapper2 = mock(ExtMallSkuMapper.class);
        ExtMallSpuMapper spuMapper2 = mock(ExtMallSpuMapper.class);
        MallAfterSaleLifecycleService lifecycle2 = new MallAfterSaleLifecycleService(
                afterSaleMapper, orderMapper, itemMapper, skuMapper2, spuMapper2, emptyProvider(), null
        );
        ExtMallAfterSale returnRefund = new ExtMallAfterSale();
        returnRefund.setId(2L);
        returnRefund.setTenantId(0L);
        returnRefund.setOrderId(101L);
        returnRefund.setOrderNo("MO101");
        returnRefund.setAfterSaleType("RETURN_REFUND");
        returnRefund.setStatus("REFUNDING");
        returnRefund.setPayRefundNo("RF2");
        when(afterSaleMapper.selectOne(any())).thenReturn(returnRefund);

        lifecycle2.completeRefundIdempotent(0L, "MO101", "RF2", LocalDateTime.now());
        verify(skuMapper2, never()).restoreStockAtomically(any(), any(), any(Integer.class));
        verify(skuMapper2).decrementSoldCount(0L, 20L, 2);
        verify(spuMapper2).decrementSalesCount(0L, 10L, 2);
    }

    @Test
    @DisplayName("售后申请应拦截超 6 张/越权凭证（128034）、重复在途售后（128031）与 COMPLETED 窗口超期（128032）")
    void shouldGuardEvidenceWindowAndDuplicateAfterSale() {
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);

        SolidExtMallProperties props = new SolidExtMallProperties();
        props.setAfterSaleWindowDays(7);
        MallMediaUrlResolver urlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), props);
        MallMediaStorageHelper mediaHelper = new MallMediaStorageHelper(emptyProvider(), urlResolver, props);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-25T10:00:00Z"), ZONE);

        MallAfterSaleService service = new MallAfterSaleService(
                afterSaleMapper, orderMapper, itemMapper, singleTenantGuard(),
                mediaHelper, urlResolver, new MallLockSupport(new InMemoryMallDistributedLock()),
                props, null, fixedClock
        );

        // 超过 6 张凭证
        MallAfterSaleApplyRequest tooManyEv = new MallAfterSaleApplyRequest();
        tooManyEv.setOrderNo("MO1");
        tooManyEv.setAfterSaleType("RETURN_REFUND");
        tooManyEv.setReason("质量问题");
        tooManyEv.setEvidenceKeys(List.of(
                "mall-after-sale/0/9/1.png", "mall-after-sale/0/9/2.png", "mall-after-sale/0/9/3.png",
                "mall-after-sale/0/9/4.png", "mall-after-sale/0/9/5.png", "mall-after-sale/0/9/6.png",
                "mall-after-sale/0/9/7.png"
        ));
        assertThatThrownBy(() -> service.applyAfterSale(0L, 9L, tooManyEv))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.AFTER_SALE_EVIDENCE_INVALID.getCode());

        // COMPLETED 超过 7 天窗口期 -> 128032
        ExtMallOrder expiredOrder = new ExtMallOrder();
        expiredOrder.setId(50L);
        expiredOrder.setTenantId(0L);
        expiredOrder.setMemberId(9L);
        expiredOrder.setOrderNo("MO-OLD");
        expiredOrder.setStatus("COMPLETED");
        expiredOrder.setAfterSaleStatus("NONE");
        expiredOrder.setReceiveTime(LocalDateTime.now(fixedClock).minusDays(8));
        when(orderMapper.selectOne(any())).thenReturn(expiredOrder);
        when(afterSaleMapper.selectCount(any())).thenReturn(0L);

        MallAfterSaleApplyRequest lateReq = new MallAfterSaleApplyRequest();
        lateReq.setOrderNo("MO-OLD");
        lateReq.setAfterSaleType("RETURN_REFUND");
        lateReq.setReason("超时退货");
        assertThatThrownBy(() -> service.applyAfterSale(0L, 9L, lateReq))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.AFTER_SALE_WINDOW_EXPIRED.getCode());

        // 同单已存在进行中售后 -> 128031
        ExtMallOrder activeOrder = new ExtMallOrder();
        activeOrder.setId(51L);
        activeOrder.setTenantId(0L);
        activeOrder.setMemberId(9L);
        activeOrder.setOrderNo("MO-DUP");
        activeOrder.setStatus("PENDING_SHIP");
        activeOrder.setAfterSaleStatus("IN_PROGRESS");
        when(orderMapper.selectOne(any())).thenReturn(activeOrder);

        MallAfterSaleApplyRequest dupReq = new MallAfterSaleApplyRequest();
        dupReq.setOrderNo("MO-DUP");
        dupReq.setAfterSaleType("REFUND_ONLY");
        dupReq.setReason("重复申请");
        assertThatThrownBy(() -> service.applyAfterSale(0L, 9L, dupReq))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.AFTER_SALE_DUPLICATE.getCode());

        // REFUNDING 态严禁买家撤销 -> 128033
        ExtMallAfterSale refunding = new ExtMallAfterSale();
        refunding.setId(77L);
        refunding.setAfterSaleNo("MA77");
        refunding.setStatus("REFUNDING");
        refunding.setAfterSaleType("REFUND_ONLY");
        when(afterSaleMapper.selectOne(any())).thenReturn(refunding);
        assertThatThrownBy(() -> service.cancelAfterSale(0L, 9L, "MA77"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED.getCode());
    }

    @Test
    @DisplayName("可拨动 Clock 直调三合一扫表：REFUNDING 失败回退重试递增 outRefundBizNo，发货满 7 天自动收货")
    void shouldExecuteMaintenanceSchedulerWithClockAndIncrementRetrySeq() {
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        PayGatewayService gateway = mock(PayGatewayService.class);
        when(gateway.isAvailable()).thenReturn(true);

        ExtMallAfterSale applied = new ExtMallAfterSale();
        applied.setId(88L);
        applied.setTenantId(0L);
        applied.setAfterSaleNo("MA88");
        applied.setOrderId(880L);
        applied.setOrderNo("MO880");
        applied.setAfterSaleType("REFUND_ONLY");
        applied.setStatus("APPLIED");
        applied.setRefundAmount(new BigDecimal("30.00"));
        applied.setRetrySeq(1);
        applied.setReason("发错货");
        ExtMallOrder order = new ExtMallOrder();
        order.setId(880L);
        order.setTenantId(0L);
        order.setPayOrderNo("PO880");
        when(afterSaleMapper.selectOne(any())).thenReturn(applied);
        when(orderMapper.selectOne(any())).thenReturn(order);
        when(afterSaleMapper.update(eq(null), any())).thenReturn(1);
        when(gateway.refund(any(PayRefundCommand.class))).thenReturn(new PayRefundResult(
                true, "RF88", "PO880", PayRefundState.PENDING, new BigDecimal("30.00"), null, null, null
        ));

        MallAfterSaleLifecycleService asLifecycle = new MallAfterSaleLifecycleService(
                afterSaleMapper, orderMapper, itemMapper, skuMapper, spuMapper, singleProvider(gateway), null
        );
        asLifecycle.triggerPayRefund(0L, 88L, "二次重试");

        ArgumentCaptor<PayRefundCommand> refundCaptor = ArgumentCaptor.forClass(PayRefundCommand.class);
        verify(gateway).refund(refundCaptor.capture());
        assertThat(refundCaptor.getValue().outRefundBizNo()).isEqualTo("MA88-R2");

        // 发货满 7 天且无在途售后自动收货
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-25T10:00:00Z"), ZONE);
        ExtMallOrder shipped = new ExtMallOrder();
        shipped.setId(900L);
        shipped.setTenantId(0L);
        shipped.setOrderNo("MO900");
        shipped.setStatus("SHIPPED");
        shipped.setAfterSaleStatus("NONE");
        shipped.setShipTime(LocalDateTime.now(fixedClock).minusDays(8));

        Page<ExtMallOrder> orderPage = new Page<>(1, 200, false);
        orderPage.setRecords(List.of(shipped));
        when(orderMapper.selectPage(any(), any())).thenReturn(orderPage);
        when(afterSaleMapper.selectCount(any())).thenReturn(0L);
        when(orderMapper.update(eq(null), any())).thenReturn(1);

        SolidExtMallProperties props = new SolidExtMallProperties();
        props.getScheduler().setEnabled(false); // 关闭自动调度，验证直调入口
        MallOrderMaintenanceScheduler scheduler = new MallOrderMaintenanceScheduler(
                orderMapper, afterSaleMapper,
                new MallOrderLifecycleService(orderMapper, itemMapper, skuMapper, spuMapper,
                        singleProvider(gateway), new MallLockSupport(new InMemoryMallDistributedLock()),
                        props, new MockEnvironment(), null),
                asLifecycle,
                new MallLockSupport(new InMemoryMallDistributedLock()),
                props,
                fixedClock
        );
        assertThat(scheduler.scanAutoReceiveOrders()).isEqualTo(1);
    }

    @Test
    @DisplayName("PayRefundedEvent 须标注 REQUIRES_NEW；售后 C 端 6 端点零 @Anonymous/@OperateLog，后台 5 端点写操作全挂 @OperateLog")
    void shouldPassRefundEventAndControllerAnnotationGuards() throws Exception {
        Method onRefunded = MallPayEventListener.class.getMethod("onPayRefunded", PayRefundedEvent.class);
        assertThat(onRefunded.getAnnotation(Transactional.class).propagation())
                .isEqualTo(Propagation.REQUIRES_NEW);

        SaCheckLogin appLogin = MallAfterSaleController.class.getAnnotation(SaCheckLogin.class);
        assertThat(appLogin).isNotNull();
        assertThat(appLogin.type()).isEqualTo(SolidConstants.APP_LOGIN_TYPE);
        assertThat(MallAfterSaleController.class.isAnnotationPresent(Anonymous.class)).isFalse();
        int appCount = 0;
        for (Method m : MallAfterSaleController.class.getDeclaredMethods()) {
            boolean isEndpoint = m.isAnnotationPresent(GetMapping.class)
                    || m.isAnnotationPresent(PostMapping.class)
                    || m.isAnnotationPresent(PutMapping.class)
                    || m.isAnnotationPresent(DeleteMapping.class);
            if (isEndpoint) {
                appCount++;
                assertThat(m.isAnnotationPresent(Anonymous.class)).isFalse();
                assertThat(m.isAnnotationPresent(OperateLog.class)).isFalse();
            }
        }
        assertThat(appCount).isEqualTo(6);

        int adminCount = 0;
        for (Method m : MallAfterSaleAdminController.class.getDeclaredMethods()) {
            boolean isGet = m.isAnnotationPresent(GetMapping.class);
            boolean isWrite = m.isAnnotationPresent(PostMapping.class)
                    || m.isAnnotationPresent(PutMapping.class)
                    || m.isAnnotationPresent(DeleteMapping.class);
            if (isGet || isWrite) {
                adminCount++;
                assertThat(m.isAnnotationPresent(Anonymous.class)).isFalse();
                assertThat(m.isAnnotationPresent(SaCheckPermission.class)).isTrue();
                if (isWrite) {
                    assertThat(m.isAnnotationPresent(OperateLog.class)).isTrue();
                }
            }
        }
        assertThat(adminCount).isEqualTo(5);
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
