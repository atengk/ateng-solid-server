package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.mall.entity.ExtMallAddress;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallCartItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallCheckoutSource;
import io.github.atengk.solid.ext.mall.enums.MallOrderAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.enums.MallSaleStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAddressMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCartItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallOrderCreateRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderPageQuery;
import io.github.atengk.solid.ext.mall.request.MallOrderPreviewRequest;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallOrderTokenStore;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallOrderAfterSaleSummaryVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderItemVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderPreviewVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * C 端结算预览、防跳价防重防超卖下单、订单查询（含惰性过期）、取消与确认收货业务服务。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallOrderService {

    /**
     * 下单防重令牌键前缀
     */
    public static final String ORDER_TOKEN_KEY_PREFIX = "mall:order-token:";

    private final ExtMallOrderMapper orderMapper;
    private final ExtMallOrderItemMapper orderItemMapper;
    private final ExtMallSpuMapper spuMapper;
    private final ExtMallSkuMapper skuMapper;
    private final ExtMallCartItemMapper cartItemMapper;
    private final ExtMallAddressMapper addressMapper;
    private final ExtMallAfterSaleMapper afterSaleMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaUrlResolver mediaUrlResolver;
    private final MallOrderTokenStore orderTokenStore;
    private final MallOrderLifecycleService lifecycleService;
    private final SolidExtMallProperties properties;
    private final TransactionTemplate transactionTemplate;

    /**
     * 双源（{@code CART}/{@code DIRECT_BUY}）结算预览（零前端传价，固定包邮）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param request  预览请求
     * @return 预览视图（含 {@code payAvailable} 与 {@code mockPayEnabled} 能力位）
     */
    public MallOrderPreviewVO previewOrder(long tenantId, long memberId, MallOrderPreviewRequest request) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        MallCheckoutSource source = requireSource(request.getSource());
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            List<CheckoutLine> lines = resolveCheckoutLines(
                    tenantId, memberId, source, request.getSkuId(), request.getQty()
            );
            BigDecimal goodsAmount = BigDecimal.ZERO;
            int totalQty = 0;
            List<MallOrderItemVO> items = new ArrayList<>(lines.size());
            for (CheckoutLine line : lines) {
                goodsAmount = goodsAmount.add(line.subtotal());
                totalQty += line.qty();
                items.add(MallOrderItemVO.builder()
                        .spuId(line.spu().getId())
                        .skuId(line.sku().getId())
                        .spuName(line.spu().getSpuName())
                        .specLabel(line.sku().getSpecLabel())
                        .imageKey(line.imageKey())
                        .imageUrl(mediaUrlResolver.resolvePublicUrl(line.imageKey()))
                        .unitPrice(line.unitPrice())
                        .qty(line.qty())
                        .subtotal(line.subtotal())
                        .build());
            }
            return MallOrderPreviewVO.builder()
                    .source(source.getCode())
                    .items(items)
                    .goodsAmount(goodsAmount)
                    .freightAmount(BigDecimal.ZERO.setScale(2))
                    .payAmount(goodsAmount)
                    .totalQty(totalQty)
                    .payAvailable(lifecycleService.isPayAvailable())
                    .mockPayEnabled(lifecycleService.isMockPayAllowed())
                    .availablePayChannels(lifecycleService.listAvailablePayChannels(tenantId))
                    .build();
        });
    }

    /**
     * 提交订单（防跳价、会员维度防重令牌、按 {@code skuId} 升序原子条件扣库、同事务清购物车）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param request  提交订单请求
     * @return 新建订单视图
     */
    public MallOrderVO createOrder(long tenantId, long memberId, MallOrderCreateRequest request) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        MallCheckoutSource source = requireSource(request.getSource());
        String tokenKey = null;
        if (StringUtils.hasText(request.getClientOrderToken())) {
            tokenKey = ORDER_TOKEN_KEY_PREFIX + tenantId + ":" + memberId + ":" + request.getClientOrderToken().trim();
            int ttlSeconds = properties != null && properties.getLimits() != null
                    ? Math.max(10, properties.getLimits().getClientOrderTokenTtlSeconds())
                    : 300;
            if (!orderTokenStore.tryReserve(tokenKey, Duration.ofSeconds(ttlSeconds))) {
                throw new BusinessException(ExtMallResultCode.ORDER_DUPLICATE_SUBMIT);
            }
        }
        try {
            MallOrderVO created = executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
                ExtMallAddress address = addressMapper.selectOne(
                        Wrappers.<ExtMallAddress>lambdaQuery()
                                .eq(ExtMallAddress::getTenantId, tenantId)
                                .eq(ExtMallAddress::getMemberId, memberId)
                                .eq(ExtMallAddress::getId, request.getAddressId())
                );
                if (address == null) {
                    throw new BusinessException(ExtMallResultCode.ADDRESS_NOT_FOUND);
                }
                List<CheckoutLine> lines = resolveCheckoutLines(
                        tenantId, memberId, source, request.getSkuId(), request.getQty()
                );
                BigDecimal goodsAmount = BigDecimal.ZERO;
                for (CheckoutLine line : lines) {
                    goodsAmount = goodsAmount.add(line.subtotal());
                }
                BigDecimal freightAmount = BigDecimal.ZERO.setScale(2);
                BigDecimal payAmount = goodsAmount.add(freightAmount);
                if (request.getExpectedPayAmount() != null
                        && request.getExpectedPayAmount().compareTo(payAmount) != 0) {
                    throw new BusinessException(ExtMallResultCode.ORDER_PRICE_CHANGED);
                }

                // 防死锁有序原子条件扣库：严格按 skuId 升序执行 stock >= qty 更新
                List<CheckoutLine> sortedLines = lines.stream()
                        .sorted(Comparator.comparing(l -> l.sku().getId()))
                        .toList();
                for (CheckoutLine line : sortedLines) {
                    int deducted = skuMapper.deductStockAtomically(tenantId, line.sku().getId(), line.qty());
                    if (deducted <= 0) {
                        throw new BusinessException(ExtMallResultCode.STOCK_INSUFFICIENT);
                    }
                }

                LocalDateTime now = LocalDateTime.now();
                LocalDateTime expireTime = properties != null
                        ? properties.resolveOrderExpireTime(now)
                        : now.plusMinutes(SolidExtMallProperties.DEFAULT_ORDER_EXPIRE_MINUTES);
                String orderNo = "MO" + IdWorker.getIdStr();
                ExtMallOrder order = new ExtMallOrder();
                order.setTenantId(tenantId);
                order.setOrderNo(orderNo);
                order.setMemberId(memberId);
                order.setStatus(MallOrderStatus.PENDING_PAY.getCode());
                order.setAfterSaleStatus(MallOrderAfterSaleStatus.NONE.getCode());
                order.setGoodsAmount(goodsAmount);
                order.setFreightAmount(freightAmount);
                order.setPayAmount(payAmount);
                order.setReceiverName(address.getReceiverName());
                order.setReceiverPhone(address.getReceiverPhone());
                order.setReceiverRegion(address.getProvinceName() + address.getCityName() + address.getDistrictName());
                order.setReceiverAddress(address.getDetailAddress());
                order.setBuyerRemark(trimToNull(request.getBuyerRemark()));
                order.setPayAnomaly(0);
                order.setExpireTime(expireTime);
                orderMapper.insert(order);

                List<ExtMallOrderItem> orderItems = new ArrayList<>(sortedLines.size());
                List<Long> settledCartSkuIds = new ArrayList<>(sortedLines.size());
                for (CheckoutLine line : sortedLines) {
                    ExtMallOrderItem item = new ExtMallOrderItem();
                    item.setTenantId(tenantId);
                    item.setOrderId(order.getId());
                    item.setOrderNo(orderNo);
                    item.setSpuId(line.spu().getId());
                    item.setSkuId(line.sku().getId());
                    item.setSpuName(line.spu().getSpuName());
                    item.setSpecLabel(line.sku().getSpecLabel());
                    item.setImageUrl(line.imageKey());
                    item.setUnitPrice(line.unitPrice());
                    item.setQty(line.qty());
                    item.setSubtotal(line.subtotal());
                    orderItemMapper.insert(item);
                    orderItems.add(item);
                    settledCartSkuIds.add(line.sku().getId());
                }

                if (source == MallCheckoutSource.CART && !settledCartSkuIds.isEmpty()) {
                    cartItemMapper.delete(
                            Wrappers.<ExtMallCartItem>lambdaQuery()
                                    .eq(ExtMallCartItem::getTenantId, tenantId)
                                    .eq(ExtMallCartItem::getMemberId, memberId)
                                    .in(ExtMallCartItem::getSkuId, settledCartSkuIds)
                    );
                }
                return toOrderVO(order, orderItems, null, List.of());
            }));
            created.setAvailablePayChannels(lifecycleService.listAvailablePayChannels(tenantId));
            return created;
        } catch (RuntimeException | Error ex) {
            if (tokenKey != null) {
                orderTokenStore.release(tokenKey);
            }
            throw ex;
        }
    }

    /**
     * 分页查询当前会员本人订单列表。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param query    分页筛选参数
     * @return 标准分页结果
     */
    public PageResult<MallOrderVO> pageMemberOrders(long tenantId, long memberId, MallOrderPageQuery query) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            LambdaQueryWrapper<ExtMallOrder> wrapper = Wrappers.<ExtMallOrder>lambdaQuery()
                    .eq(ExtMallOrder::getTenantId, tenantId)
                    .eq(ExtMallOrder::getMemberId, memberId)
                    .orderByDesc(ExtMallOrder::getCreateTime)
                    .orderByDesc(ExtMallOrder::getId);
            if (query != null && StringUtils.hasText(query.getStatus())) {
                MallOrderStatus status = MallOrderStatus.fromCode(query.getStatus());
                wrapper.eq(ExtMallOrder::getStatus, status != null ? status.getCode() : query.getStatus().trim());
            }
            Page<ExtMallOrder> page = orderMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
            List<ExtMallOrder> orders = page.getRecords();
            if (CollectionUtils.isEmpty(orders)) {
                return PageResult.of(Collections.emptyList(), page.getTotal(), pageNum, pageSize);
            }
            Map<Long, List<ExtMallOrderItem>> itemsMap = loadOrderItemsMap(tenantId, orders);
            Map<Long, MallOrderAfterSaleSummaryVO> afterSaleMap = loadLatestAfterSaleMap(tenantId, orders);
            List<String> availablePayChannels = lifecycleService.listAvailablePayChannels(tenantId);
            List<MallOrderVO> vos = orders.stream()
                    .map(o -> toOrderVO(
                            o,
                            itemsMap.getOrDefault(o.getId(), List.of()),
                            afterSaleMap.get(o.getId()),
                            availablePayChannels
                    ))
                    .toList();
            return PageResult.of(vos, page.getTotal(), pageNum, pageSize);
        });
    }

    /**
     * 查询本人订单详情（含读写侧惰性过期拦截与收银能力位）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param orderNo  商城订单号
     * @return 订单详情视图
     */
    public MallOrderVO getMemberOrderDetail(long tenantId, long memberId, String orderNo) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        ExtMallOrder order = requireOwnOrder(tenantId, memberId, orderNo);
        if (MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())
                && order.getExpireTime() != null
                && !LocalDateTime.now().isBefore(order.getExpireTime())) {
            lifecycleService.lazyExpireIfNeeded(tenantId, orderNo);
            order = requireOwnOrder(tenantId, memberId, orderNo);
        }
        ExtMallOrder finalOrder = order;
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            List<ExtMallOrderItem> items = orderItemMapper.selectList(
                    Wrappers.<ExtMallOrderItem>lambdaQuery()
                            .eq(ExtMallOrderItem::getTenantId, tenantId)
                            .eq(ExtMallOrderItem::getOrderId, finalOrder.getId())
                            .orderByAsc(ExtMallOrderItem::getId)
            );
            MallOrderAfterSaleSummaryVO latestAfterSale = loadLatestAfterSale(tenantId, finalOrder.getId());
            return toOrderVO(
                    finalOrder,
                    items != null ? items : List.of(),
                    latestAfterSale,
                    lifecycleService.listAvailablePayChannels(tenantId)
            );
        });
    }

    /**
     * 买家主动取消未支付订单（严格执行先查后关与原子回补库存）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param orderNo  商城订单号
     * @return 更新后的订单视图
     */
    public MallOrderVO cancelMemberOrder(long tenantId, long memberId, String orderNo) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        ExtMallOrder order = requireOwnOrder(tenantId, memberId, orderNo);
        if (!MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())) {
            throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
        }
        lifecycleService.closePendingOrderWithQueryFirst(tenantId, orderNo, "买家主动取消", true);
        return getMemberOrderDetail(tenantId, memberId, orderNo);
    }

    /**
     * 买家确认收货（仅 {@code SHIPPED} 且无进行中售后允许）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param orderNo  商城订单号
     * @return 更新后的订单视图
     */
    public MallOrderVO confirmReceive(long tenantId, long memberId, String orderNo) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallOrder order = requireOwnOrderInternal(tenantId, memberId, orderNo);
            if (!MallOrderStatus.SHIPPED.getCode().equals(order.getStatus())) {
                throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
            }
            if (MallOrderAfterSaleStatus.IN_PROGRESS.getCode().equals(order.getAfterSaleStatus())) {
                throw new BusinessException(ExtMallResultCode.ORDER_HAS_ACTIVE_AFTER_SALE);
            }
            Long activeAfterSale = afterSaleMapper.selectCount(
                    Wrappers.<ExtMallAfterSale>lambdaQuery()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getOrderId, order.getId())
                            .in(ExtMallAfterSale::getStatus, MallAfterSaleStatus.ACTIVE_STATUSES)
            );
            if (activeAfterSale != null && activeAfterSale > 0) {
                throw new BusinessException(ExtMallResultCode.ORDER_HAS_ACTIVE_AFTER_SALE);
            }
            int updated = orderMapper.update(
                    null,
                    Wrappers.<ExtMallOrder>lambdaUpdate()
                            .eq(ExtMallOrder::getTenantId, tenantId)
                            .eq(ExtMallOrder::getId, order.getId())
                            .eq(ExtMallOrder::getStatus, MallOrderStatus.SHIPPED.getCode())
                            .set(ExtMallOrder::getStatus, MallOrderStatus.COMPLETED.getCode())
                            .set(ExtMallOrder::getReceiveTime, LocalDateTime.now())
            );
            if (updated <= 0) {
                throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
            }
        });
        return getMemberOrderDetail(tenantId, memberId, orderNo);
    }

    private List<CheckoutLine> resolveCheckoutLines(
            long tenantId,
            long memberId,
            MallCheckoutSource source,
            Long skuId,
            Integer qty
    ) {
        int maxItemQty = properties != null && properties.getLimits() != null
                ? properties.getLimits().getMaxItemQty()
                : 99;
        if (source == MallCheckoutSource.DIRECT_BUY) {
            if (skuId == null) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "直购模式必须指定规格 ID");
            }
            int buyQty = qty != null ? qty : 0;
            if (buyQty < 1 || buyQty > maxItemQty) {
                throw new BusinessException(ExtMallResultCode.ITEM_QTY_INVALID);
            }
            ExtMallSku sku = requireActiveSku(tenantId, skuId);
            ExtMallSpu spu = requireOnSaleSpu(tenantId, sku.getSpuId());
            int stock = sku.getStock() != null ? sku.getStock() : 0;
            if (buyQty > stock) {
                throw new BusinessException(ExtMallResultCode.STOCK_INSUFFICIENT);
            }
            return List.of(toCheckoutLine(spu, sku, buyQty));
        }

        List<ExtMallCartItem> selectedItems = cartItemMapper.selectList(
                Wrappers.<ExtMallCartItem>lambdaQuery()
                        .eq(ExtMallCartItem::getTenantId, tenantId)
                        .eq(ExtMallCartItem::getMemberId, memberId)
                        .eq(ExtMallCartItem::getSelected, 1)
                        .orderByAsc(ExtMallCartItem::getSkuId)
        );
        if (CollectionUtils.isEmpty(selectedItems)) {
            throw new BusinessException(ExtMallResultCode.CART_ITEM_INVALID);
        }
        List<CheckoutLine> result = new ArrayList<>(selectedItems.size());
        for (ExtMallCartItem cartItem : selectedItems) {
            int buyQty = cartItem.getQty() != null ? cartItem.getQty() : 0;
            if (buyQty < 1 || buyQty > maxItemQty) {
                throw new BusinessException(ExtMallResultCode.ITEM_QTY_INVALID);
            }
            ExtMallSku sku = skuMapper.selectOne(
                    Wrappers.<ExtMallSku>lambdaQuery()
                            .eq(ExtMallSku::getTenantId, tenantId)
                            .eq(ExtMallSku::getId, cartItem.getSkuId())
            );
            if (sku == null || !CommonStatusEnum.NORMAL.getCode().equals(sku.getStatus())) {
                throw new BusinessException(ExtMallResultCode.CART_ITEM_INVALID);
            }
            ExtMallSpu spu = spuMapper.selectOne(
                    Wrappers.<ExtMallSpu>lambdaQuery()
                            .eq(ExtMallSpu::getTenantId, tenantId)
                            .eq(ExtMallSpu::getId, sku.getSpuId())
            );
            if (spu == null || !MallSaleStatus.ON_SALE.getCode().equals(spu.getSaleStatus())) {
                throw new BusinessException(ExtMallResultCode.CART_ITEM_INVALID);
            }
            int stock = sku.getStock() != null ? sku.getStock() : 0;
            if (buyQty > stock) {
                throw new BusinessException(ExtMallResultCode.STOCK_INSUFFICIENT);
            }
            result.add(toCheckoutLine(spu, sku, buyQty));
        }
        return result;
    }

    private CheckoutLine toCheckoutLine(ExtMallSpu spu, ExtMallSku sku, int qty) {
        BigDecimal unitPrice = sku.getPrice() != null ? sku.getPrice() : BigDecimal.ZERO;
        BigDecimal subtotal = unitPrice.multiply(BigDecimal.valueOf(qty));
        String imageKey = StringUtils.hasText(sku.getImageUrl()) ? sku.getImageUrl() : spu.getCoverUrl();
        return new CheckoutLine(spu, sku, qty, unitPrice, subtotal, imageKey);
    }

    private ExtMallOrder requireOwnOrder(long tenantId, long memberId, String orderNo) {
        return TenantContextHolder.runWithTenant(tenantId, () -> requireOwnOrderInternal(tenantId, memberId, orderNo));
    }

    private ExtMallOrder requireOwnOrderInternal(long tenantId, long memberId, String orderNo) {
        ExtMallOrder order = orderMapper.selectOne(
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getMemberId, memberId)
                        .eq(ExtMallOrder::getOrderNo, orderNo)
        );
        if (order == null) {
            throw new BusinessException(ExtMallResultCode.ORDER_NOT_FOUND);
        }
        return order;
    }

    private ExtMallSku requireActiveSku(long tenantId, Long skuId) {
        ExtMallSku sku = skuMapper.selectOne(
                Wrappers.<ExtMallSku>lambdaQuery()
                        .eq(ExtMallSku::getTenantId, tenantId)
                        .eq(ExtMallSku::getId, skuId)
        );
        if (sku == null || !CommonStatusEnum.NORMAL.getCode().equals(sku.getStatus())) {
            throw new BusinessException(ExtMallResultCode.SKU_NOT_FOUND);
        }
        return sku;
    }

    private ExtMallSpu requireOnSaleSpu(long tenantId, Long spuId) {
        ExtMallSpu spu = spuMapper.selectOne(
                Wrappers.<ExtMallSpu>lambdaQuery()
                        .eq(ExtMallSpu::getTenantId, tenantId)
                        .eq(ExtMallSpu::getId, spuId)
        );
        if (spu == null) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_NOT_FOUND);
        }
        if (!MallSaleStatus.ON_SALE.getCode().equals(spu.getSaleStatus())) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_NOT_ON_SALE);
        }
        return spu;
    }

    private Map<Long, List<ExtMallOrderItem>> loadOrderItemsMap(long tenantId, List<ExtMallOrder> orders) {
        List<Long> orderIds = orders.stream().map(ExtMallOrder::getId).toList();
        List<ExtMallOrderItem> items = orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .in(ExtMallOrderItem::getOrderId, orderIds)
                        .orderByAsc(ExtMallOrderItem::getId)
        );
        if (CollectionUtils.isEmpty(items)) {
            return Collections.emptyMap();
        }
        Map<Long, List<ExtMallOrderItem>> map = new HashMap<>();
        for (ExtMallOrderItem item : items) {
            map.computeIfAbsent(item.getOrderId(), k -> new ArrayList<>()).add(item);
        }
        return map;
    }

    private Map<Long, MallOrderAfterSaleSummaryVO> loadLatestAfterSaleMap(long tenantId, List<ExtMallOrder> orders) {
        List<Long> orderIds = orders.stream().map(ExtMallOrder::getId).toList();
        List<ExtMallAfterSale> rows = afterSaleMapper.selectList(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .in(ExtMallAfterSale::getOrderId, orderIds)
                        .orderByDesc(ExtMallAfterSale::getCreateTime)
                        .orderByDesc(ExtMallAfterSale::getId)
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyMap();
        }
        Map<Long, MallOrderAfterSaleSummaryVO> result = new HashMap<>();
        for (ExtMallAfterSale row : rows) {
            result.putIfAbsent(row.getOrderId(), toAfterSaleSummaryVO(row));
        }
        return result;
    }

    private MallOrderAfterSaleSummaryVO loadLatestAfterSale(long tenantId, Long orderId) {
        ExtMallAfterSale row = afterSaleMapper.selectOne(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .eq(ExtMallAfterSale::getOrderId, orderId)
                        .orderByDesc(ExtMallAfterSale::getCreateTime)
                        .orderByDesc(ExtMallAfterSale::getId)
                        .last("LIMIT 1")
        );
        return row != null ? toAfterSaleSummaryVO(row) : null;
    }

    private MallOrderVO toOrderVO(
            ExtMallOrder order,
            List<ExtMallOrderItem> items,
            MallOrderAfterSaleSummaryVO latestAfterSale,
            List<String> availablePayChannels
    ) {
        List<MallOrderItemVO> itemVOs = items.stream()
                .map(i -> MallOrderItemVO.builder()
                        .id(i.getId())
                        .spuId(i.getSpuId())
                        .skuId(i.getSkuId())
                        .spuName(i.getSpuName())
                        .specLabel(i.getSpecLabel())
                        .imageKey(i.getImageUrl())
                        .imageUrl(mediaUrlResolver.resolvePublicUrl(i.getImageUrl()))
                        .unitPrice(i.getUnitPrice())
                        .qty(i.getQty())
                        .subtotal(i.getSubtotal())
                        .build())
                .toList();
        return MallOrderVO.builder()
                .id(order.getId())
                .orderNo(order.getOrderNo())
                .status(order.getStatus())
                .afterSaleStatus(order.getAfterSaleStatus())
                .goodsAmount(order.getGoodsAmount())
                .freightAmount(order.getFreightAmount())
                .payAmount(order.getPayAmount())
                .receiverName(order.getReceiverName())
                .receiverPhone(order.getReceiverPhone())
                .receiverRegion(order.getReceiverRegion())
                .receiverAddress(order.getReceiverAddress())
                .buyerRemark(order.getBuyerRemark())
                .payOrderNo(order.getPayOrderNo())
                .payChannel(order.getPayChannel())
                .payTime(order.getPayTime())
                .expireTime(order.getExpireTime())
                .shipCompany(order.getShipCompany())
                .shipNo(order.getShipNo())
                .shipTime(order.getShipTime())
                .receiveTime(order.getReceiveTime())
                .closeTime(order.getCloseTime())
                .closeReason(order.getCloseReason())
                .createTime(order.getCreateTime())
                .payAvailable(lifecycleService.isPayAvailable())
                .mockPayEnabled(lifecycleService.isMockPayAllowed())
                .availablePayChannels(availablePayChannels != null ? availablePayChannels : List.of())
                .items(itemVOs)
                .latestAfterSale(latestAfterSale)
                .build();
    }

    private static MallOrderAfterSaleSummaryVO toAfterSaleSummaryVO(ExtMallAfterSale row) {
        return MallOrderAfterSaleSummaryVO.builder()
                .id(row.getId())
                .afterSaleNo(row.getAfterSaleNo())
                .afterSaleType(row.getAfterSaleType())
                .status(row.getStatus())
                .refundAmount(row.getRefundAmount())
                .createTime(row.getCreateTime())
                .build();
    }

    private static MallCheckoutSource requireSource(String raw) {
        MallCheckoutSource source = MallCheckoutSource.fromCode(raw);
        if (source == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "结算来源仅支持 CART 或 DIRECT_BUY");
        }
        return source;
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private record CheckoutLine(
            ExtMallSpu spu,
            ExtMallSku sku,
            int qty,
            BigDecimal unitPrice,
            BigDecimal subtotal,
            String imageKey
    ) {
    }
}
