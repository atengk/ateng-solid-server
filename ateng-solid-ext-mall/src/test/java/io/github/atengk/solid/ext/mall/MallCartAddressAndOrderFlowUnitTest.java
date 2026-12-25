package io.github.atengk.solid.ext.mall;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.annotation.FieldSensitive;
import io.github.atengk.boot.core.enums.SensitiveType;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.idempotent.annotation.Idempotent;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.mall.controller.MallAddressController;
import io.github.atengk.solid.ext.mall.controller.MallCartController;
import io.github.atengk.solid.ext.mall.controller.MallOrderAdminController;
import io.github.atengk.solid.ext.mall.controller.MallOrderController;
import io.github.atengk.solid.ext.mall.entity.ExtMallAddress;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallCartItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAddressMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCartItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallAddressSaveRequest;
import io.github.atengk.solid.ext.mall.request.MallCartAddRequest;
import io.github.atengk.solid.ext.mall.request.MallCartUpdateRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderCreateRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderShipRequest;
import io.github.atengk.solid.ext.mall.service.MallAddressService;
import io.github.atengk.solid.ext.mall.service.MallCartService;
import io.github.atengk.solid.ext.mall.service.MallOrderAdminService;
import io.github.atengk.solid.ext.mall.service.MallOrderLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallOrderService;
import io.github.atengk.solid.ext.mall.support.InMemoryMallDistributedLock;
import io.github.atengk.solid.ext.mall.support.InMemoryMallOrderTokenStore;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallAddressVO;
import io.github.atengk.solid.ext.mall.vo.MallCartVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderAdminDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderAdminPageItemVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 购物车、收货地址、防跳价防重防超卖下单（含多线程并发扣库）及后台订单履约与注解守卫测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class MallCartAddressAndOrderFlowUnitTest {

    @BeforeAll
    static void initMybatisTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, ExtMallCartItem.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallAddress.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallSpu.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallSku.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallOrder.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallOrderItem.class);
        TableInfoHelper.initTableInfo(assistant, ExtMallAfterSale.class);
    }

    @Test
    @DisplayName("购物车应强校 50 种上限（128016）、单品 99 件上限（128020）并标记失效 SKU 禁止勾选（128017）")
    void shouldEnforceCartLimitsAndInvalidMarking() {
        ExtMallCartItemMapper cartMapper = mock(ExtMallCartItemMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        SolidExtMallProperties props = new SolidExtMallProperties();
        MallMediaUrlResolver urlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), props);
        MallCartService cartService = new MallCartService(
                cartMapper, spuMapper, skuMapper, singleTenantGuard(), urlResolver, props
        );

        // 单品超过 99 件
        assertThatThrownBy(() -> cartService.addItem(0L, 100L, new MallCartAddRequest(1L, 100)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.ITEM_QTY_INVALID.getCode());

        // 超过 50 种 SKU
        ExtMallSku sku = activeSku(1L, 10L, new BigDecimal("20.00"), 50);
        ExtMallSpu spu = onSaleSpu(10L);
        when(skuMapper.selectOne(any())).thenReturn(sku);
        when(spuMapper.selectOne(any())).thenReturn(spu);
        when(cartMapper.selectOne(any())).thenReturn(null);
        when(cartMapper.selectCount(any())).thenReturn(50L);
        assertThatThrownBy(() -> cartService.addItem(0L, 100L, new MallCartAddRequest(1L, 1)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.CART_LIMIT_EXCEEDED.getCode());

        // 已下架商品标记 invalid 且不可勾选
        ExtMallCartItem cartRow = new ExtMallCartItem();
        cartRow.setId(500L);
        cartRow.setSpuId(10L);
        cartRow.setSkuId(1L);
        cartRow.setQty(1);
        cartRow.setSelected(1);
        ExtMallSpu offSaleSpu = onSaleSpu(10L);
        offSaleSpu.setSaleStatus("OFF_SALE");
        when(cartMapper.selectList(any())).thenReturn(List.of(cartRow));
        when(spuMapper.selectList(any())).thenReturn(List.of(offSaleSpu));
        when(skuMapper.selectList(any())).thenReturn(List.of(sku));

        MallCartVO cart = cartService.getCart(0L, 100L);
        assertThat(cart.getItems()).hasSize(1);
        assertThat(cart.getItems().get(0).isInvalid()).isTrue();
        assertThat(cart.getSelectedAmount()).isEqualByComparingTo(BigDecimal.ZERO);

        when(cartMapper.selectOne(any())).thenReturn(cartRow);
        when(spuMapper.selectOne(any())).thenReturn(offSaleSpu);
        assertThatThrownBy(() -> cartService.updateItems(0L, 100L, new MallCartUpdateRequest(1L, null, 1, null)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.CART_ITEM_INVALID.getCode());
    }

    @Test
    @DisplayName("收货地址应强校 20 条上限（128019）、首条自动默认、明文返回与跨会员 IDOR 越权拦截（128018）")
    void shouldEnforceAddressLimitsDefaultAndIdorGuard() {
        ExtMallAddressMapper addressMapper = mock(ExtMallAddressMapper.class);
        MallAddressService addressService = new MallAddressService(
                addressMapper, singleTenantGuard(), new SolidExtMallProperties(), null
        );

        MallAddressSaveRequest req = new MallAddressSaveRequest();
        req.setReceiverName("张三");
        req.setReceiverPhone("13800138000");
        req.setProvinceName("广东省");
        req.setCityName("深圳市");
        req.setDistrictName("南山区");
        req.setDetailAddress("科技园 1 号");

        when(addressMapper.selectCount(any())).thenReturn(20L);
        assertThatThrownBy(() -> addressService.createAddress(0L, 100L, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.ADDRESS_LIMIT_EXCEEDED.getCode());

        // 首条自动设为默认且返回明文手机号
        when(addressMapper.selectCount(any())).thenReturn(0L);
        MallAddressVO created = addressService.createAddress(0L, 100L, req);
        assertThat(created.getIsDefault()).isEqualTo(1);
        assertThat(created.getReceiverPhone()).isEqualTo("13800138000");

        // 跨会员越权拦截
        when(addressMapper.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> addressService.deleteAddress(0L, 101L, 999L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.ADDRESS_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("下单应支持防跳价（128023）、防重令牌（128024）与回滚释放重试，并验证多线程并发原子扣库零超卖")
    void shouldEnforcePriceGuardTokenRetryAndConcurrentStockDeduction() throws Exception {
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper orderItemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallCartItemMapper cartMapper = mock(ExtMallCartItemMapper.class);
        ExtMallAddressMapper addressMapper = mock(ExtMallAddressMapper.class);
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);

        SolidExtMallProperties props = new SolidExtMallProperties();
        MallMediaUrlResolver urlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), props);
        InMemoryMallOrderTokenStore tokenStore = new InMemoryMallOrderTokenStore();
        MallOrderLifecycleService lifecycleService = new MallOrderLifecycleService(
                orderMapper, orderItemMapper, skuMapper, spuMapper, emptyProvider(),
                new MallLockSupport(new InMemoryMallDistributedLock()), props, new MockEnvironment(), null
        );
        MallOrderService orderService = new MallOrderService(
                orderMapper, orderItemMapper, spuMapper, skuMapper, cartMapper, addressMapper, afterSaleMapper,
                singleTenantGuard(), urlResolver, tokenStore, lifecycleService, props, null
        );

        ExtMallAddress addr = new ExtMallAddress();
        addr.setId(10L);
        addr.setReceiverName("李四");
        addr.setReceiverPhone("13900139000");
        addr.setProvinceName("浙江省");
        addr.setCityName("杭州市");
        addr.setDistrictName("西湖区");
        addr.setDetailAddress("文三路 88 号");
        when(addressMapper.selectOne(any())).thenReturn(addr);
        when(spuMapper.selectOne(any())).thenReturn(onSaleSpu(20L));
        when(skuMapper.selectOne(any())).thenReturn(activeSku(201L, 20L, new BigDecimal("100.00"), 5));

        // 1. expectedPayAmount 不一致触发 128023，且释放令牌允许修正后重试
        MallOrderCreateRequest changedReq = new MallOrderCreateRequest();
        changedReq.setSource("DIRECT_BUY");
        changedReq.setSkuId(201L);
        changedReq.setQty(1);
        changedReq.setAddressId(10L);
        changedReq.setExpectedPayAmount(new BigDecimal("88.00"));
        changedReq.setClientOrderToken("TOKEN-RETRY-1");
        assertThatThrownBy(() -> orderService.createOrder(0L, 100L, changedReq))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.ORDER_PRICE_CHANGED.getCode());

        // 2. 相同令牌修正价格后可重试成功，二次重复提交抛 128024
        AtomicInteger remainingStock = new AtomicInteger(5);
        when(skuMapper.deductStockAtomically(anyLong(), anyLong(), anyInt())).thenAnswer(inv -> {
            int qty = inv.getArgument(2);
            while (true) {
                int current = remainingStock.get();
                if (current < qty) {
                    return 0;
                }
                if (remainingStock.compareAndSet(current, current - qty)) {
                    return 1;
                }
            }
        });
        changedReq.setExpectedPayAmount(new BigDecimal("100.00"));
        MallOrderVO created = orderService.createOrder(0L, 100L, changedReq);
        assertThat(created.getOrderNo()).startsWith("MO");
        assertThat(created.getPayAmount()).isEqualByComparingTo("100.00");
        verify(cartMapper, never()).delete(any());

        assertThatThrownBy(() -> orderService.createOrder(0L, 100L, changedReq))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.ORDER_DUPLICATE_SUBMIT.getCode());

        // 3. 多线程并发原子扣库：库存 4、12 线程并发各买 1 件，恰好 4 成功、8 抛 128015
        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger okCount = new AtomicInteger(0);
        AtomicInteger insufficientCount = new AtomicInteger(0);
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    MallOrderCreateRequest req = new MallOrderCreateRequest();
                    req.setSource("DIRECT_BUY");
                    req.setSkuId(201L);
                    req.setQty(1);
                    req.setAddressId(10L);
                    req.setClientOrderToken("CONC-" + idx);
                    orderService.createOrder(0L, 100L + idx, req);
                    okCount.incrementAndGet();
                } catch (BusinessException ex) {
                    if (ExtMallResultCode.STOCK_INSUFFICIENT.getCode().equals(ex.getCode())) {
                        insufficientCount.incrementAndGet();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        ready.await();
        start.countDown();
        done.await();
        pool.shutdown();
        assertThat(okCount.get()).isEqualTo(4);
        assertThat(insufficientCount.get()).isEqualTo(8);
        assertThat(remainingStock.get()).isZero();
    }

    @Test
    @DisplayName("后台订单分页脱敏/详情明文，且在途售后应阻断发货（128026）")
    void shouldMaskListPhoneAndBlockShipWhenAfterSaleActive() throws Exception {
        Field pagePhone = MallOrderAdminPageItemVO.class.getDeclaredField("receiverPhone");
        FieldSensitive sensitive = pagePhone.getAnnotation(FieldSensitive.class);
        assertThat(sensitive).isNotNull();
        assertThat(sensitive.value()).isEqualTo(SensitiveType.MOBILE_PHONE);

        Field detailPhone = MallOrderAdminDetailVO.class.getDeclaredField("receiverPhone");
        assertThat(detailPhone.getAnnotation(FieldSensitive.class)).isNull();

        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper itemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);
        MallMediaUrlResolver urlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), new SolidExtMallProperties());
        MallOrderAdminService adminService = new MallOrderAdminService(
                orderMapper, itemMapper, afterSaleMapper, singleTenantGuard(), urlResolver, emptyProvider()
        );

        ExtMallOrder pendingShip = new ExtMallOrder();
        pendingShip.setId(88L);
        pendingShip.setTenantId(0L);
        pendingShip.setStatus("PENDING_SHIP");
        pendingShip.setAfterSaleStatus("IN_PROGRESS");
        when(orderMapper.selectOne(any())).thenReturn(pendingShip);
        assertThatThrownBy(() -> adminService.shipOrder(88L, new MallOrderShipRequest("顺丰", "SF123456")))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtMallResultCode.ORDER_HAS_ACTIVE_AFTER_SALE.getCode());
    }

    @Test
    @DisplayName("注解守卫：C 端 3 控制器 17 端点零 @Anonymous 零 @OperateLog 且下单挂 @Idempotent；后台 5 端点写操作全挂 @OperateLog")
    void shouldPassControllerAnnotationGuards() {
        List<Class<?>> appControllers = List.of(
                MallCartController.class,
                MallAddressController.class,
                MallOrderController.class
        );
        int appEndpoints = 0;
        boolean foundCreateIdempotent = false;
        for (Class<?> clazz : appControllers) {
            SaCheckLogin classLogin = clazz.getAnnotation(SaCheckLogin.class);
            assertThat(classLogin).isNotNull();
            assertThat(classLogin.type()).isEqualTo(SolidConstants.APP_LOGIN_TYPE);
            assertThat(clazz.isAnnotationPresent(Anonymous.class)).isFalse();
            for (Method m : clazz.getDeclaredMethods()) {
                boolean isEndpoint = m.isAnnotationPresent(GetMapping.class)
                        || m.isAnnotationPresent(PostMapping.class)
                        || m.isAnnotationPresent(PutMapping.class)
                        || m.isAnnotationPresent(DeleteMapping.class);
                if (isEndpoint) {
                    appEndpoints++;
                    assertThat(m.isAnnotationPresent(Anonymous.class)).isFalse();
                    assertThat(m.isAnnotationPresent(OperateLog.class)).isFalse();
                    if (clazz == MallOrderController.class && "create".equals(m.getName())) {
                        foundCreateIdempotent = m.isAnnotationPresent(Idempotent.class);
                    }
                }
            }
        }
        assertThat(appEndpoints).isEqualTo(17);
        assertThat(foundCreateIdempotent).isTrue();

        int adminEndpoints = 0;
        for (Method m : MallOrderAdminController.class.getDeclaredMethods()) {
            boolean isGet = m.isAnnotationPresent(GetMapping.class);
            boolean isWrite = m.isAnnotationPresent(PostMapping.class)
                    || m.isAnnotationPresent(PutMapping.class)
                    || m.isAnnotationPresent(DeleteMapping.class);
            if (isGet || isWrite) {
                adminEndpoints++;
                assertThat(m.isAnnotationPresent(Anonymous.class)).isFalse();
                assertThat(m.isAnnotationPresent(SaCheckPermission.class)).isTrue();
                if (isWrite) {
                    assertThat(m.isAnnotationPresent(OperateLog.class)).isTrue();
                }
            }
        }
        assertThat(adminEndpoints).isEqualTo(5);
    }

    @Test
    @DisplayName("非生产下单应在秒级超时覆写为 0 时按分钟计算，大于 0 时按秒级覆写计算过期时间")
    void shouldUseSecondOverrideWhenCreatingOrderInNonProd() {
        ExtMallOrderMapper orderMapper = mock(ExtMallOrderMapper.class);
        ExtMallOrderItemMapper orderItemMapper = mock(ExtMallOrderItemMapper.class);
        ExtMallSpuMapper spuMapper = mock(ExtMallSpuMapper.class);
        ExtMallSkuMapper skuMapper = mock(ExtMallSkuMapper.class);
        ExtMallCartItemMapper cartMapper = mock(ExtMallCartItemMapper.class);
        ExtMallAddressMapper addressMapper = mock(ExtMallAddressMapper.class);
        ExtMallAfterSaleMapper afterSaleMapper = mock(ExtMallAfterSaleMapper.class);

        SolidExtMallProperties props = new SolidExtMallProperties();
        MallMediaUrlResolver urlResolver = new MallMediaUrlResolver(emptyProvider(), emptyProvider(), props);
        InMemoryMallOrderTokenStore tokenStore = new InMemoryMallOrderTokenStore();
        MallOrderLifecycleService lifecycleService = new MallOrderLifecycleService(
                orderMapper, orderItemMapper, skuMapper, spuMapper, emptyProvider(),
                new MallLockSupport(new InMemoryMallDistributedLock()), props, new MockEnvironment(), null
        );
        MallOrderService orderService = new MallOrderService(
                orderMapper, orderItemMapper, spuMapper, skuMapper, cartMapper, addressMapper, afterSaleMapper,
                singleTenantGuard(), urlResolver, tokenStore, lifecycleService, props, null
        );

        ExtMallAddress addr = new ExtMallAddress();
        addr.setId(10L);
        addr.setReceiverName("张三");
        addr.setReceiverPhone("13900139001");
        addr.setProvinceName("浙江省");
        addr.setCityName("杭州市");
        addr.setDistrictName("西湖区");
        addr.setDetailAddress("文三路 99 号");
        when(addressMapper.selectOne(any())).thenReturn(addr);
        when(spuMapper.selectOne(any())).thenReturn(onSaleSpu(30L));
        when(skuMapper.selectOne(any())).thenReturn(activeSku(301L, 30L, new BigDecimal("50.00"), 10));
        when(skuMapper.deductStockAtomically(anyLong(), anyLong(), anyInt())).thenReturn(1);

        MallOrderCreateRequest minuteReq = new MallOrderCreateRequest();
        minuteReq.setSource("DIRECT_BUY");
        minuteReq.setSkuId(301L);
        minuteReq.setQty(1);
        minuteReq.setAddressId(10L);
        minuteReq.setClientOrderToken("TOKEN-EXPIRE-MIN");
        LocalDateTime beforeMin = LocalDateTime.now();
        MallOrderVO minuteOrder = orderService.createOrder(0L, 100L, minuteReq);
        LocalDateTime afterMin = LocalDateTime.now();
        assertThat(minuteOrder.getExpireTime())
                .isAfterOrEqualTo(beforeMin.plusMinutes(30))
                .isBeforeOrEqualTo(afterMin.plusMinutes(30));

        props.setOrderExpireSecondsOverride(25);
        MallOrderCreateRequest secondReq = new MallOrderCreateRequest();
        secondReq.setSource("DIRECT_BUY");
        secondReq.setSkuId(301L);
        secondReq.setQty(1);
        secondReq.setAddressId(10L);
        secondReq.setClientOrderToken("TOKEN-EXPIRE-SEC");
        LocalDateTime beforeSec = LocalDateTime.now();
        MallOrderVO secondOrder = orderService.createOrder(0L, 100L, secondReq);
        LocalDateTime afterSec = LocalDateTime.now();
        assertThat(secondOrder.getExpireTime())
                .isAfterOrEqualTo(beforeSec.plusSeconds(25))
                .isBeforeOrEqualTo(afterSec.plusSeconds(25));
    }

    private static ExtMallSpu onSaleSpu(Long id) {
        ExtMallSpu spu = new ExtMallSpu();
        spu.setId(id);
        spu.setTenantId(0L);
        spu.setSpuName("示范精品茶壶");
        spu.setCoverUrl("public/0/mall/product/pot.png");
        spu.setSaleStatus("ON_SALE");
        return spu;
    }

    private static ExtMallSku activeSku(Long id, Long spuId, BigDecimal price, int stock) {
        ExtMallSku sku = new ExtMallSku();
        sku.setId(id);
        sku.setTenantId(0L);
        sku.setSpuId(spuId);
        sku.setSpecLabel("默认规格");
        sku.setPrice(price);
        sku.setStock(stock);
        sku.setStatus(0);
        return sku;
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
