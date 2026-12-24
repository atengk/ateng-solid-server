package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.mall.entity.ExtMallCartItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallSaleStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCartItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallCartAddRequest;
import io.github.atengk.solid.ext.mall.request.MallCartDeleteRequest;
import io.github.atengk.solid.ext.mall.request.MallCartUpdateRequest;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallCartItemVO;
import io.github.atengk.solid.ext.mall.vo.MallCartVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * C 端会员购物车业务服务（物理表 {@code ext_mall_cart_item}，严控 50 种 SKU 与单品 99 件上限）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallCartService {

    private final ExtMallCartItemMapper cartItemMapper;
    private final ExtMallSpuMapper spuMapper;
    private final ExtMallSkuMapper skuMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaUrlResolver mediaUrlResolver;
    private final SolidExtMallProperties properties;

    /**
     * 查询当前会员购物车全量明细与有效勾选汇总。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @return 购物车聚合视图
     */
    public MallCartVO getCart(long tenantId, long memberId) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        return TenantContextHolder.runWithTenant(tenantId, () -> buildCartVO(tenantId, memberId));
    }

    /**
     * 向购物车加入或累加指定规格商品。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param request  加购请求
     * @return 最新购物车聚合视图
     */
    public MallCartVO addItem(long tenantId, long memberId, MallCartAddRequest request) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        int maxItemQty = maxItemQty();
        int maxCartItems = maxCartItems();
        int addQty = request.getQty() != null ? request.getQty() : 0;
        if (addQty < 1 || addQty > maxItemQty) {
            throw new BusinessException(ExtMallResultCode.ITEM_QTY_INVALID);
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallSku sku = requireActiveSku(tenantId, request.getSkuId());
            ExtMallSpu spu = requireOnSaleSpu(tenantId, sku.getSpuId());
            ExtMallCartItem existing = cartItemMapper.selectOne(
                    Wrappers.<ExtMallCartItem>lambdaQuery()
                            .eq(ExtMallCartItem::getTenantId, tenantId)
                            .eq(ExtMallCartItem::getMemberId, memberId)
                            .eq(ExtMallCartItem::getSkuId, sku.getId())
            );
            int availableStock = sku.getStock() != null ? sku.getStock() : 0;
            if (existing != null) {
                int newQty = (existing.getQty() != null ? existing.getQty() : 0) + addQty;
                if (newQty > maxItemQty) {
                    throw new BusinessException(ExtMallResultCode.ITEM_QTY_INVALID);
                }
                if (newQty > availableStock) {
                    throw new BusinessException(ExtMallResultCode.STOCK_INSUFFICIENT);
                }
                existing.setQty(newQty);
                existing.setSelected(1);
                cartItemMapper.updateById(existing);
            } else {
                Long kindCount = cartItemMapper.selectCount(
                        Wrappers.<ExtMallCartItem>lambdaQuery()
                                .eq(ExtMallCartItem::getTenantId, tenantId)
                                .eq(ExtMallCartItem::getMemberId, memberId)
                );
                if (kindCount != null && kindCount >= maxCartItems) {
                    throw new BusinessException(ExtMallResultCode.CART_LIMIT_EXCEEDED);
                }
                if (addQty > availableStock) {
                    throw new BusinessException(ExtMallResultCode.STOCK_INSUFFICIENT);
                }
                ExtMallCartItem created = new ExtMallCartItem();
                created.setTenantId(tenantId);
                created.setMemberId(memberId);
                created.setSpuId(spu.getId());
                created.setSkuId(sku.getId());
                created.setQty(addQty);
                created.setSelected(1);
                cartItemMapper.insert(created);
            }
            return buildCartVO(tenantId, memberId);
        });
    }

    /**
     * 修改购物车单条数量/勾选状态，或批量全选/取消全选（自动跳过失效商品）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param request  更新请求
     * @return 最新购物车聚合视图
     */
    public MallCartVO updateItems(long tenantId, long memberId, MallCartUpdateRequest request) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            if (request.getSelectAll() != null) {
                boolean selectAll = Boolean.TRUE.equals(request.getSelectAll());
                List<ExtMallCartItem> rows = loadMemberCartItems(tenantId, memberId);
                if (!rows.isEmpty()) {
                    Map<Long, ExtMallSpu> spuMap = loadSpus(tenantId, rows);
                    Map<Long, ExtMallSku> skuMap = loadSkus(tenantId, rows);
                    for (ExtMallCartItem row : rows) {
                        int target = selectAll && evaluateInvalidReason(row, spuMap.get(row.getSpuId()), skuMap.get(row.getSkuId())) == null
                                ? 1 : 0;
                        if (!Integer.valueOf(target).equals(row.getSelected())) {
                            row.setSelected(target);
                            cartItemMapper.updateById(row);
                        }
                    }
                }
                return buildCartVO(tenantId, memberId);
            }
            if (request.getSkuId() == null) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "请指定要更新的规格 ID");
            }
            ExtMallCartItem existing = cartItemMapper.selectOne(
                    Wrappers.<ExtMallCartItem>lambdaQuery()
                            .eq(ExtMallCartItem::getTenantId, tenantId)
                            .eq(ExtMallCartItem::getMemberId, memberId)
                            .eq(ExtMallCartItem::getSkuId, request.getSkuId())
            );
            if (existing == null) {
                throw new BusinessException(ExtMallResultCode.CART_ITEM_INVALID);
            }
            int nextQty = existing.getQty() != null ? existing.getQty() : 1;
            if (request.getQty() != null) {
                int maxItemQty = maxItemQty();
                if (request.getQty() < 1 || request.getQty() > maxItemQty) {
                    throw new BusinessException(ExtMallResultCode.ITEM_QTY_INVALID);
                }
                ExtMallSku sku = requireActiveSku(tenantId, existing.getSkuId());
                requireOnSaleSpu(tenantId, sku.getSpuId());
                int stock = sku.getStock() != null ? sku.getStock() : 0;
                if (request.getQty() > stock) {
                    throw new BusinessException(ExtMallResultCode.STOCK_INSUFFICIENT);
                }
                nextQty = request.getQty();
                existing.setQty(nextQty);
            }
            if (request.getSelected() != null) {
                if (request.getSelected() == 1) {
                    ExtMallSku sku = skuMapper.selectOne(
                            Wrappers.<ExtMallSku>lambdaQuery()
                                    .eq(ExtMallSku::getTenantId, tenantId)
                                    .eq(ExtMallSku::getId, existing.getSkuId())
                    );
                    ExtMallSpu spu = sku != null ? spuMapper.selectOne(
                            Wrappers.<ExtMallSpu>lambdaQuery()
                                    .eq(ExtMallSpu::getTenantId, tenantId)
                                    .eq(ExtMallSpu::getId, sku.getSpuId())
                    ) : null;
                    ExtMallCartItem checkItem = new ExtMallCartItem();
                    checkItem.setQty(nextQty);
                    if (evaluateInvalidReason(checkItem, spu, sku) != null) {
                        throw new BusinessException(ExtMallResultCode.CART_ITEM_INVALID);
                    }
                }
                existing.setSelected(request.getSelected());
            }
            cartItemMapper.updateById(existing);
            return buildCartVO(tenantId, memberId);
        });
    }

    /**
     * 物理删除当前会员购物车中的指定 SKU 项。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param request  移除请求
     * @return 最新购物车聚合视图
     */
    public MallCartVO deleteItems(long tenantId, long memberId, MallCartDeleteRequest request) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            cartItemMapper.delete(
                    Wrappers.<ExtMallCartItem>lambdaQuery()
                            .eq(ExtMallCartItem::getTenantId, tenantId)
                            .eq(ExtMallCartItem::getMemberId, memberId)
                            .in(ExtMallCartItem::getSkuId, request.getSkuIds())
            );
            return buildCartVO(tenantId, memberId);
        });
    }

    private MallCartVO buildCartVO(long tenantId, long memberId) {
        List<ExtMallCartItem> rows = loadMemberCartItems(tenantId, memberId);
        if (rows.isEmpty()) {
            return MallCartVO.builder()
                    .items(Collections.emptyList())
                    .selectedAmount(BigDecimal.ZERO)
                    .selectedQty(0)
                    .totalQty(0)
                    .allSelected(false)
                    .build();
        }
        Map<Long, ExtMallSpu> spuMap = loadSpus(tenantId, rows);
        Map<Long, ExtMallSku> skuMap = loadSkus(tenantId, rows);

        List<MallCartItemVO> items = new ArrayList<>(rows.size());
        BigDecimal selectedAmount = BigDecimal.ZERO;
        int selectedQty = 0;
        int totalQty = 0;
        int validCount = 0;
        int validSelectedCount = 0;

        for (ExtMallCartItem row : rows) {
            ExtMallSpu spu = spuMap.get(row.getSpuId());
            ExtMallSku sku = skuMap.get(row.getSkuId());
            String invalidReason = evaluateInvalidReason(row, spu, sku);
            boolean invalid = invalidReason != null;
            int qty = row.getQty() != null ? row.getQty() : 0;
            BigDecimal price = sku != null && sku.getPrice() != null ? sku.getPrice() : BigDecimal.ZERO;
            BigDecimal subtotal = price.multiply(BigDecimal.valueOf(qty));
            int selected = !invalid && Integer.valueOf(1).equals(row.getSelected()) ? 1 : 0;
            totalQty += qty;
            if (!invalid) {
                validCount++;
                if (selected == 1) {
                    validSelectedCount++;
                    selectedQty += qty;
                    selectedAmount = selectedAmount.add(subtotal);
                }
            }
            String imageKey = sku != null && StringUtils.hasText(sku.getImageUrl())
                    ? sku.getImageUrl()
                    : (spu != null ? spu.getCoverUrl() : null);
            items.add(MallCartItemVO.builder()
                    .id(row.getId())
                    .spuId(row.getSpuId())
                    .skuId(row.getSkuId())
                    .spuName(spu != null ? spu.getSpuName() : "商品已失效")
                    .specLabel(sku != null ? sku.getSpecLabel() : "")
                    .imageUrl(mediaUrlResolver.resolvePublicUrl(imageKey))
                    .price(price)
                    .marketPrice(sku != null ? sku.getMarketPrice() : null)
                    .stock(sku != null && sku.getStock() != null ? sku.getStock() : 0)
                    .qty(qty)
                    .selected(selected)
                    .subtotal(subtotal)
                    .invalid(invalid)
                    .invalidReason(invalidReason)
                    .build());
        }
        return MallCartVO.builder()
                .items(items)
                .selectedAmount(selectedAmount)
                .selectedQty(selectedQty)
                .totalQty(totalQty)
                .allSelected(validCount > 0 && validSelectedCount == validCount)
                .build();
    }

    private List<ExtMallCartItem> loadMemberCartItems(long tenantId, long memberId) {
        List<ExtMallCartItem> rows = cartItemMapper.selectList(
                Wrappers.<ExtMallCartItem>lambdaQuery()
                        .eq(ExtMallCartItem::getTenantId, tenantId)
                        .eq(ExtMallCartItem::getMemberId, memberId)
                        .orderByDesc(ExtMallCartItem::getUpdateTime)
                        .orderByDesc(ExtMallCartItem::getId)
        );
        return rows != null ? rows : Collections.emptyList();
    }

    private Map<Long, ExtMallSpu> loadSpus(long tenantId, List<ExtMallCartItem> rows) {
        Set<Long> spuIds = new HashSet<>();
        for (ExtMallCartItem row : rows) {
            if (row.getSpuId() != null) {
                spuIds.add(row.getSpuId());
            }
        }
        if (spuIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<ExtMallSpu> spus = spuMapper.selectList(
                Wrappers.<ExtMallSpu>lambdaQuery()
                        .eq(ExtMallSpu::getTenantId, tenantId)
                        .in(ExtMallSpu::getId, spuIds)
        );
        if (CollectionUtils.isEmpty(spus)) {
            return Collections.emptyMap();
        }
        Map<Long, ExtMallSpu> result = new HashMap<>(spus.size());
        for (ExtMallSpu spu : spus) {
            result.put(spu.getId(), spu);
        }
        return result;
    }

    private Map<Long, ExtMallSku> loadSkus(long tenantId, List<ExtMallCartItem> rows) {
        Set<Long> skuIds = new HashSet<>();
        for (ExtMallCartItem row : rows) {
            if (row.getSkuId() != null) {
                skuIds.add(row.getSkuId());
            }
        }
        if (skuIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<ExtMallSku> skus = skuMapper.selectList(
                Wrappers.<ExtMallSku>lambdaQuery()
                        .eq(ExtMallSku::getTenantId, tenantId)
                        .in(ExtMallSku::getId, skuIds)
        );
        if (CollectionUtils.isEmpty(skus)) {
            return Collections.emptyMap();
        }
        Map<Long, ExtMallSku> result = new HashMap<>(skus.size());
        for (ExtMallSku sku : skus) {
            result.put(sku.getId(), sku);
        }
        return result;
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

    private static String evaluateInvalidReason(ExtMallCartItem row, ExtMallSpu spu, ExtMallSku sku) {
        if (spu == null || !MallSaleStatus.ON_SALE.getCode().equals(spu.getSaleStatus())) {
            return "商品已下架或删除";
        }
        if (sku == null || !CommonStatusEnum.NORMAL.getCode().equals(sku.getStatus())) {
            return "规格已停用或删除";
        }
        int stock = sku.getStock() != null ? sku.getStock() : 0;
        if (stock <= 0) {
            return "商品已售罄";
        }
        int qty = row.getQty() != null ? row.getQty() : 0;
        if (qty > stock) {
            return "库存不足";
        }
        return null;
    }

    private int maxCartItems() {
        return properties != null && properties.getLimits() != null
                ? properties.getLimits().getMaxCartItems()
                : 50;
    }

    private int maxItemQty() {
        return properties != null && properties.getLimits() != null
                ? properties.getLimits().getMaxItemQty()
                : 99;
    }
}
