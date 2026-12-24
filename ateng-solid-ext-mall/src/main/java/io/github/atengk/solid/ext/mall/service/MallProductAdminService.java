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
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallCategory;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.enums.MallSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallSpecMode;
import io.github.atengk.solid.ext.mall.enums.MallStockAdjustMode;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCategoryMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.request.MallDetailBlockDTO;
import io.github.atengk.solid.ext.mall.request.MallProductPageQuery;
import io.github.atengk.solid.ext.mall.request.MallProductSaveRequest;
import io.github.atengk.solid.ext.mall.request.MallProductStatusRequest;
import io.github.atengk.solid.ext.mall.request.MallSkuSaveItemDTO;
import io.github.atengk.solid.ext.mall.request.MallSkuStockAdjustRequest;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallProductJsonCodec;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallDetailBlockVO;
import io.github.atengk.solid.ext.mall.vo.MallProductDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallProductPageItemVO;
import io.github.atengk.solid.ext.mall.vo.MallSkuVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 后台商品 SPU 与 SKU 聚合管理服务。
 * <p>
 * 新建与编辑采用单事务差量聚合提交，保留历史 SKU 库存与销量；强制 {@code detail_blocks_json} 纯结构化无 HTML，
 * 上架强校验有效启用 SKU（{@code 128012}），删除强校验下架态及零在途订单/售后（{@code 128011}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallProductAdminService {

    private final ExtMallSpuMapper spuMapper;
    private final ExtMallSkuMapper skuMapper;
    private final ExtMallCategoryMapper categoryMapper;
    private final ExtMallOrderItemMapper orderItemMapper;
    private final ExtMallOrderMapper orderMapper;
    private final ExtMallAfterSaleMapper afterSaleMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaStorageHelper mediaStorageHelper;
    private final MallMediaUrlResolver mediaUrlResolver;
    private final MallProductJsonCodec productJsonCodec;
    private final TransactionTemplate transactionTemplate;

    /**
     * 分页查询后台商品列表（自动回填分类名与各商品 SKU 总库存）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<MallProductPageItemVO> pageProducts(MallProductPageQuery query) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        LambdaQueryWrapper<ExtMallSpu> wrapper = Wrappers.<ExtMallSpu>lambdaQuery()
                .eq(ExtMallSpu::getTenantId, tenantId)
                .orderByAsc(ExtMallSpu::getSort)
                .orderByDesc(ExtMallSpu::getId);
        if (query != null) {
            if (StringUtils.hasText(query.getKeyword())) {
                String kw = query.getKeyword().trim();
                wrapper.and(w -> w.like(ExtMallSpu::getSpuName, kw).or().like(ExtMallSpu::getSpuCode, kw));
            }
            if (query.getCategoryId() != null) {
                List<Long> categoryIds = resolveCategoryFilterIds(tenantId, query.getCategoryId());
                wrapper.in(ExtMallSpu::getCategoryId, categoryIds);
            }
            if (StringUtils.hasText(query.getSaleStatus())) {
                MallSaleStatus saleStatus = MallSaleStatus.fromCode(query.getSaleStatus());
                wrapper.eq(ExtMallSpu::getSaleStatus,
                        saleStatus != null ? saleStatus.getCode() : query.getSaleStatus().trim());
            }
            if (query.getIsRecommended() != null) {
                wrapper.eq(ExtMallSpu::getIsRecommended, query.getIsRecommended());
            }
        }
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtMallSpu> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> spuMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<ExtMallSpu> records = page.getRecords();
        if (CollectionUtils.isEmpty(records)) {
            return PageResult.of(Collections.emptyList(), page.getTotal(), pageNum, pageSize);
        }
        Map<Long, String> categoryNameMap = loadCategoryNames(tenantId, records);
        Map<Long, Integer> totalStockMap = loadTotalStocks(tenantId, records);
        List<MallProductPageItemVO> items = records.stream()
                .map(spu -> toPageItemVO(
                        spu,
                        categoryNameMap.getOrDefault(spu.getCategoryId(), ""),
                        totalStockMap.getOrDefault(spu.getId(), 0)
                ))
                .toList();
        return PageResult.of(items, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 查询商品聚合详情（含全量未删 SKU 与纯结构化详情图文块）。
     *
     * @param id 商品 SPU 主键
     * @return 商品详情视图
     */
    public MallProductDetailVO getProductDetail(Long id) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallSpu spu = requireSpu(tenantId, id);
        return buildDetailVO(tenantId, spu);
    }

    /**
     * 单事务聚合新建商品 SPU 与 SKU 集合。
     *
     * @param request 聚合新建参数
     * @return 新建后完整商品详情视图
     */
    public MallProductDetailVO createProduct(MallProductSaveRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        MallSpecMode specMode = requireSpecMode(request.getSpecMode());
        MallSaleStatus targetStatus = StringUtils.hasText(request.getSaleStatus())
                ? requireSaleStatus(request.getSaleStatus())
                : MallSaleStatus.DRAFT;
        requireCategoryExists(tenantId, request.getCategoryId());
        String coverKey = mediaStorageHelper.validatePersistablePublicMediaKey(
                tenantId, request.getCoverUrl(), true, "商品封面图"
        );
        String sliderImagesJson = productJsonCodec.encodeSliderImages(tenantId, request.getSliderImages());
        String detailBlocksJson = productJsonCodec.encodeDetailBlocks(tenantId, request.getDetailBlocks());
        String specSchemaJson = productJsonCodec.encodeSpecSchema(specMode, request.getSpecSchema());
        List<PreparedSku> preparedSkus = prepareSkus(tenantId, specMode, request.getSkus(), Collections.emptyMap());
        PriceRange priceRange = computePriceRangeAndValidateOnSale(targetStatus, preparedSkus);

        String spuCode = StringUtils.hasText(request.getSpuCode())
                ? request.getSpuCode().trim()
                : "SPU" + IdWorker.getIdStr();
        assertSpuCodeUnique(tenantId, spuCode, null);
        assertSkuCodesUniqueInDb(tenantId, preparedSkus);

        try {
            ExtMallSpu savedSpu = executeInTransaction(() -> {
                ExtMallSpu spu = new ExtMallSpu();
                spu.setTenantId(tenantId);
                spu.setSpuCode(spuCode);
                spu.setSpuName(request.getSpuName().trim());
                spu.setSubtitle(trimToNull(request.getSubtitle()));
                spu.setCategoryId(request.getCategoryId());
                spu.setSpecMode(specMode.getCode());
                spu.setSpecSchemaJson(specSchemaJson);
                spu.setCoverUrl(coverKey);
                spu.setSliderImagesJson(sliderImagesJson);
                spu.setDetailBlocksJson(detailBlocksJson);
                spu.setMinPrice(priceRange.minPrice());
                spu.setMaxPrice(priceRange.maxPrice());
                spu.setSalesCount(0);
                spu.setIsRecommended(request.getIsRecommended() != null ? request.getIsRecommended() : 0);
                spu.setSaleStatus(targetStatus.getCode());
                spu.setSort(request.getSort() != null ? request.getSort() : 0);
                TenantContextHolder.runWithTenant(tenantId, () -> spuMapper.insert(spu));

                for (PreparedSku item : preparedSkus) {
                    ExtMallSku sku = new ExtMallSku();
                    sku.setTenantId(tenantId);
                    sku.setSpuId(spu.getId());
                    sku.setSkuCode(item.skuCode());
                    sku.setSpecLabel(item.spec().specLabel());
                    sku.setSpecValuesJson(item.spec().specValuesJson());
                    sku.setPrice(item.price());
                    sku.setMarketPrice(item.marketPrice());
                    sku.setStock(item.initialStock());
                    sku.setSoldCount(0);
                    sku.setImageUrl(item.imageKey());
                    sku.setStatus(item.status());
                    TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.insert(sku));
                }
                return spu;
            });
            return buildDetailVO(tenantId, savedSpu);
        } catch (DuplicateKeyException ex) {
            throw translateDuplicateKey(ex);
        }
    }

    /**
     * 单事务差量聚合编辑商品 SPU 与 SKU（保留既有 SKU 历史库存与销量，被移除旧 SKU 置停用不物理删）。
     *
     * @param id      商品 SPU 主键
     * @param request 聚合编辑参数
     * @return 更新后完整商品详情视图
     */
    public MallProductDetailVO updateProduct(Long id, MallProductSaveRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallSpu spu = requireSpu(tenantId, id);
        MallSpecMode specMode = requireSpecMode(request.getSpecMode());
        MallSaleStatus targetStatus = StringUtils.hasText(request.getSaleStatus())
                ? requireSaleStatus(request.getSaleStatus())
                : MallSaleStatus.fromCode(spu.getSaleStatus());
        if (targetStatus == null) {
            targetStatus = MallSaleStatus.DRAFT;
        }
        requireCategoryExists(tenantId, request.getCategoryId());
        String coverKey = mediaStorageHelper.validatePersistablePublicMediaKey(
                tenantId, request.getCoverUrl(), true, "商品封面图"
        );
        String sliderImagesJson = productJsonCodec.encodeSliderImages(tenantId, request.getSliderImages());
        String detailBlocksJson = productJsonCodec.encodeDetailBlocks(tenantId, request.getDetailBlocks());
        String specSchemaJson = productJsonCodec.encodeSpecSchema(specMode, request.getSpecSchema());

        List<ExtMallSku> existingSkus = listSkusBySpuId(tenantId, id);
        Map<Long, ExtMallSku> existingSkuMap = new LinkedHashMap<>(existingSkus.size());
        for (ExtMallSku sku : existingSkus) {
            existingSkuMap.put(sku.getId(), sku);
        }

        List<PreparedSku> preparedSkus = prepareSkus(tenantId, specMode, request.getSkus(), existingSkuMap);
        PriceRange priceRange = computePriceRangeAndValidateOnSale(targetStatus, preparedSkus);

        String spuCode = StringUtils.hasText(request.getSpuCode())
                ? request.getSpuCode().trim()
                : spu.getSpuCode();
        assertSpuCodeUnique(tenantId, spuCode, id);
        assertSkuCodesUniqueInDb(tenantId, preparedSkus);

        MallSaleStatus finalTargetStatus = targetStatus;
        try {
            ExtMallSpu updatedSpu = executeInTransaction(() -> {
                spu.setSpuCode(spuCode);
                spu.setSpuName(request.getSpuName().trim());
                spu.setSubtitle(trimToNull(request.getSubtitle()));
                spu.setCategoryId(request.getCategoryId());
                spu.setSpecMode(specMode.getCode());
                spu.setSpecSchemaJson(specSchemaJson);
                spu.setCoverUrl(coverKey);
                spu.setSliderImagesJson(sliderImagesJson);
                spu.setDetailBlocksJson(detailBlocksJson);
                spu.setMinPrice(priceRange.minPrice());
                spu.setMaxPrice(priceRange.maxPrice());
                if (request.getIsRecommended() != null) {
                    spu.setIsRecommended(request.getIsRecommended());
                }
                spu.setSaleStatus(finalTargetStatus.getCode());
                if (request.getSort() != null) {
                    spu.setSort(request.getSort());
                }
                TenantContextHolder.runWithTenant(tenantId, () -> spuMapper.updateById(spu));

                Set<Long> retainedIds = new HashSet<>();
                for (PreparedSku item : preparedSkus) {
                    if (item.existingSku() != null) {
                        ExtMallSku target = item.existingSku();
                        // 严格保留既有 SKU 历史库存与销量，仅更新规格元数据、售价与启停态
                        target.setSkuCode(item.skuCode());
                        target.setSpecLabel(item.spec().specLabel());
                        target.setSpecValuesJson(item.spec().specValuesJson());
                        target.setPrice(item.price());
                        target.setMarketPrice(item.marketPrice());
                        target.setImageUrl(item.imageKey());
                        target.setStatus(item.status());
                        TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.updateById(target));
                        retainedIds.add(target.getId());
                    } else {
                        ExtMallSku created = new ExtMallSku();
                        created.setTenantId(tenantId);
                        created.setSpuId(spu.getId());
                        created.setSkuCode(item.skuCode());
                        created.setSpecLabel(item.spec().specLabel());
                        created.setSpecValuesJson(item.spec().specValuesJson());
                        created.setPrice(item.price());
                        created.setMarketPrice(item.marketPrice());
                        created.setStock(item.initialStock());
                        created.setSoldCount(0);
                        created.setImageUrl(item.imageKey());
                        created.setStatus(item.status());
                        TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.insert(created));
                    }
                }
                // 未出现在本次提交中的既有 SKU 置停用，保留历史库存与销量记录供履约审计
                for (ExtMallSku existing : existingSkus) {
                    if (!retainedIds.contains(existing.getId())
                            && !CommonStatusEnum.DISABLED.getCode().equals(existing.getStatus())) {
                        existing.setStatus(CommonStatusEnum.DISABLED.getCode());
                        TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.updateById(existing));
                    }
                }
                return spu;
            });
            return buildDetailVO(tenantId, updatedSpu);
        } catch (DuplicateKeyException ex) {
            throw translateDuplicateKey(ex);
        }
    }

    /**
     * 快捷切换商品上下架状态（上架强校验至少一条启用且售价大于 0 的 SKU）。
     *
     * @param id      商品 SPU 主键
     * @param request 状态请求
     * @return 更新后详情视图
     */
    public MallProductDetailVO updateProductStatus(Long id, MallProductStatusRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallSpu spu = requireSpu(tenantId, id);
        MallSaleStatus targetStatus = requireSaleStatus(request.getSaleStatus());
        List<ExtMallSku> skus = listSkusBySpuId(tenantId, id);
        PriceRange range = computePriceRangeFromEntities(targetStatus, skus);
        spu.setSaleStatus(targetStatus.getCode());
        spu.setMinPrice(range.minPrice());
        spu.setMaxPrice(range.maxPrice());
        TenantContextHolder.runWithTenant(tenantId, () -> spuMapper.updateById(spu));
        return buildDetailVO(tenantId, spu);
    }

    /**
     * 快捷调整指定 SKU 库存（支持 {@code SET} 覆盖、{@code INCREASE} 增加与 {@code DECREASE} 条件原子扣减）。
     *
     * @param spuId   商品 SPU 主键
     * @param skuId   规格 SKU 主键
     * @param request 调库存参数
     * @return 调整后的 SKU 视图
     */
    public MallSkuVO adjustSkuStock(Long spuId, Long skuId, MallSkuStockAdjustRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        requireSpu(tenantId, spuId);
        ExtMallSku sku = TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.selectOne(
                Wrappers.<ExtMallSku>lambdaQuery()
                        .eq(ExtMallSku::getTenantId, tenantId)
                        .eq(ExtMallSku::getSpuId, spuId)
                        .eq(ExtMallSku::getId, skuId)
        ));
        if (sku == null) {
            throw new BusinessException(ExtMallResultCode.SKU_NOT_FOUND);
        }
        MallStockAdjustMode mode = MallStockAdjustMode.fromCode(request.getMode());
        if (mode == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "调库存模式仅支持 SET、INCREASE、DECREASE");
        }
        int qty = request.getQuantity() != null ? request.getQuantity() : 0;
        if (mode == MallStockAdjustMode.SET) {
            sku.setStock(qty);
            TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.updateById(sku));
        } else if (mode == MallStockAdjustMode.INCREASE) {
            if (qty <= 0) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "增加库存数量必须大于 0");
            }
            TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.restoreStockAtomically(tenantId, skuId, qty));
        } else {
            if (qty <= 0) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "扣减库存数量必须大于 0");
            }
            int affected = TenantContextHolder.runWithTenant(
                    tenantId,
                    () -> skuMapper.deductStockAtomically(tenantId, skuId, qty)
            );
            if (affected <= 0) {
                throw new BusinessException(ExtMallResultCode.STOCK_INSUFFICIENT);
            }
        }
        ExtMallSku latest = TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.selectById(skuId));
        return toSkuVO(latest != null ? latest : sku);
    }

    /**
     * 逻辑删除商品（上架中或存在在途订单/进行中售后时禁删并抛 {@code 128011}）。
     *
     * @param id 商品 SPU 主键
     */
    public void deleteProduct(Long id) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallSpu spu = requireSpu(tenantId, id);
        if (MallSaleStatus.ON_SALE.getCode().equals(spu.getSaleStatus())) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_DELETE_FORBIDDEN);
        }
        assertNoActiveOrdersOrAfterSales(tenantId, id);
        executeInTransaction(() -> {
            TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.delete(
                    Wrappers.<ExtMallSku>lambdaQuery()
                            .eq(ExtMallSku::getTenantId, tenantId)
                            .eq(ExtMallSku::getSpuId, id)
            ));
            TenantContextHolder.runWithTenant(tenantId, () -> spuMapper.deleteById(id));
            return null;
        });
    }

    private void assertNoActiveOrdersOrAfterSales(long tenantId, Long spuId) {
        List<ExtMallOrderItem> orderItems = TenantContextHolder.runWithTenant(tenantId, () -> orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .select(ExtMallOrderItem::getOrderId)
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .eq(ExtMallOrderItem::getSpuId, spuId)
        ));
        if (CollectionUtils.isEmpty(orderItems)) {
            return;
        }
        Set<Long> orderIds = new LinkedHashSet<>();
        for (ExtMallOrderItem item : orderItems) {
            if (item.getOrderId() != null) {
                orderIds.add(item.getOrderId());
            }
        }
        if (orderIds.isEmpty()) {
            return;
        }
        Long activeOrderCount = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.selectCount(
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .in(ExtMallOrder::getId, orderIds)
                        .in(ExtMallOrder::getStatus, MallOrderStatus.ACTIVE_STATUSES)
        ));
        if (activeOrderCount != null && activeOrderCount > 0) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_DELETE_FORBIDDEN);
        }
        Long activeAfterSaleCount = TenantContextHolder.runWithTenant(tenantId, () -> afterSaleMapper.selectCount(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .in(ExtMallAfterSale::getOrderId, orderIds)
                        .in(ExtMallAfterSale::getStatus, MallAfterSaleStatus.ACTIVE_STATUSES)
        ));
        if (activeAfterSaleCount != null && activeAfterSaleCount > 0) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_DELETE_FORBIDDEN);
        }
    }

    private List<PreparedSku> prepareSkus(
            long tenantId,
            MallSpecMode specMode,
            List<MallSkuSaveItemDTO> rawSkus,
            Map<Long, ExtMallSku> existingSkuMap
    ) {
        if (CollectionUtils.isEmpty(rawSkus)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "商品至少需要配置一个 SKU");
        }
        if (specMode == MallSpecMode.SINGLE && rawSkus.size() != 1) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "单规格商品仅允许配置一个默认 SKU");
        }
        List<PreparedSku> prepared = new ArrayList<>(rawSkus.size());
        Set<String> seenCodes = new HashSet<>();
        Set<String> seenFingerprints = new HashSet<>();
        for (MallSkuSaveItemDTO item : rawSkus) {
            if (item == null || item.getPrice() == null || item.getPrice().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "SKU 售价不能为空且不能小于 0");
            }
            ExtMallSku existing = null;
            if (item.getId() != null) {
                existing = existingSkuMap.get(item.getId());
                if (existing == null) {
                    throw new BusinessException(ExtMallResultCode.SKU_NOT_FOUND);
                }
            }
            MallProductJsonCodec.NormalizedSkuSpec normalizedSpec = productJsonCodec.normalizeSkuSpec(
                    specMode,
                    item.getSpecValues(),
                    item.getSpecLabel()
            );
            if (!seenFingerprints.add(normalizedSpec.fingerprint())) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "存在重复的规格组合: " + normalizedSpec.specLabel());
            }
            String skuCode;
            if (StringUtils.hasText(item.getSkuCode())) {
                skuCode = item.getSkuCode().trim();
            } else if (existing != null && StringUtils.hasText(existing.getSkuCode())) {
                skuCode = existing.getSkuCode();
            } else {
                skuCode = "SKU" + IdWorker.getIdStr();
            }
            if (!seenCodes.add(skuCode)) {
                throw new BusinessException(ExtMallResultCode.SKU_CODE_DUPLICATE);
            }
            String imageKey = mediaStorageHelper.validatePersistablePublicMediaKey(
                    tenantId, item.getImageUrl(), false, "SKU 图片"
            );
            int status = item.getStatus() != null ? item.getStatus() : CommonStatusEnum.NORMAL.getCode();
            int initialStock = item.getStock() != null ? item.getStock() : 0;
            prepared.add(new PreparedSku(
                    existing,
                    skuCode,
                    normalizedSpec,
                    item.getPrice(),
                    item.getMarketPrice(),
                    initialStock,
                    imageKey,
                    status
            ));
        }
        return prepared;
    }

    private PriceRange computePriceRangeAndValidateOnSale(MallSaleStatus targetStatus, List<PreparedSku> skus) {
        BigDecimal min = null;
        BigDecimal max = null;
        boolean hasPositiveEnabled = false;
        for (PreparedSku sku : skus) {
            if (!CommonStatusEnum.NORMAL.getCode().equals(sku.status())) {
                continue;
            }
            BigDecimal price = sku.price();
            if (price.compareTo(BigDecimal.ZERO) > 0) {
                hasPositiveEnabled = true;
            }
            min = min == null ? price : min.min(price);
            max = max == null ? price : max.max(price);
        }
        if (targetStatus == MallSaleStatus.ON_SALE && !hasPositiveEnabled) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_ON_SALE_INVALID);
        }
        return new PriceRange(min != null ? min : BigDecimal.ZERO, max != null ? max : BigDecimal.ZERO);
    }

    private PriceRange computePriceRangeFromEntities(MallSaleStatus targetStatus, List<ExtMallSku> skus) {
        BigDecimal min = null;
        BigDecimal max = null;
        boolean hasPositiveEnabled = false;
        if (!CollectionUtils.isEmpty(skus)) {
            for (ExtMallSku sku : skus) {
                if (!CommonStatusEnum.NORMAL.getCode().equals(sku.getStatus()) || sku.getPrice() == null) {
                    continue;
                }
                BigDecimal price = sku.getPrice();
                if (price.compareTo(BigDecimal.ZERO) > 0) {
                    hasPositiveEnabled = true;
                }
                min = min == null ? price : min.min(price);
                max = max == null ? price : max.max(price);
            }
        }
        if (targetStatus == MallSaleStatus.ON_SALE && !hasPositiveEnabled) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_ON_SALE_INVALID);
        }
        return new PriceRange(min != null ? min : BigDecimal.ZERO, max != null ? max : BigDecimal.ZERO);
    }

    private void assertSpuCodeUnique(long tenantId, String spuCode, Long excludeId) {
        LambdaQueryWrapper<ExtMallSpu> wrapper = Wrappers.<ExtMallSpu>lambdaQuery()
                .eq(ExtMallSpu::getTenantId, tenantId)
                .eq(ExtMallSpu::getSpuCode, spuCode);
        if (excludeId != null) {
            wrapper.ne(ExtMallSpu::getId, excludeId);
        }
        Long count = TenantContextHolder.runWithTenant(tenantId, () -> spuMapper.selectCount(wrapper));
        if (count != null && count > 0) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_CODE_DUPLICATE);
        }
    }

    private void assertSkuCodesUniqueInDb(long tenantId, List<PreparedSku> preparedSkus) {
        List<String> codes = preparedSkus.stream().map(PreparedSku::skuCode).toList();
        if (codes.isEmpty()) {
            return;
        }
        LambdaQueryWrapper<ExtMallSku> wrapper = Wrappers.<ExtMallSku>lambdaQuery()
                .select(ExtMallSku::getId, ExtMallSku::getSkuCode)
                .eq(ExtMallSku::getTenantId, tenantId)
                .in(ExtMallSku::getSkuCode, codes);
        List<ExtMallSku> conflicts = TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.selectList(wrapper));
        if (CollectionUtils.isEmpty(conflicts)) {
            return;
        }
        Map<String, Long> codeOwnerMap = new HashMap<>(conflicts.size());
        for (ExtMallSku conflict : conflicts) {
            codeOwnerMap.put(conflict.getSkuCode(), conflict.getId());
        }
        for (PreparedSku item : preparedSkus) {
            Long ownerId = codeOwnerMap.get(item.skuCode());
            if (ownerId == null) {
                continue;
            }
            Long selfId = item.existingSku() != null ? item.existingSku().getId() : null;
            if (!Objects.equals(ownerId, selfId)) {
                throw new BusinessException(ExtMallResultCode.SKU_CODE_DUPLICATE);
            }
        }
    }

    private ExtMallSpu requireSpu(long tenantId, Long id) {
        ExtMallSpu spu = TenantContextHolder.runWithTenant(tenantId, () -> spuMapper.selectOne(
                Wrappers.<ExtMallSpu>lambdaQuery()
                        .eq(ExtMallSpu::getTenantId, tenantId)
                        .eq(ExtMallSpu::getId, id)
        ));
        if (spu == null) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_NOT_FOUND);
        }
        return spu;
    }

    private void requireCategoryExists(long tenantId, Long categoryId) {
        Long count = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectCount(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getId, categoryId)
        ));
        if (count == null || count <= 0) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_NOT_FOUND);
        }
    }

    private List<ExtMallSku> listSkusBySpuId(long tenantId, Long spuId) {
        List<ExtMallSku> list = TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.selectList(
                Wrappers.<ExtMallSku>lambdaQuery()
                        .eq(ExtMallSku::getTenantId, tenantId)
                        .eq(ExtMallSku::getSpuId, spuId)
                        .orderByAsc(ExtMallSku::getId)
        ));
        return list != null ? list : Collections.emptyList();
    }

    private List<Long> resolveCategoryFilterIds(long tenantId, Long categoryId) {
        List<ExtMallCategory> children = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectList(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .select(ExtMallCategory::getId)
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getParentId, categoryId)
        ));
        List<Long> ids = new ArrayList<>();
        ids.add(categoryId);
        if (!CollectionUtils.isEmpty(children)) {
            for (ExtMallCategory child : children) {
                ids.add(child.getId());
            }
        }
        return ids;
    }

    private Map<Long, String> loadCategoryNames(long tenantId, List<ExtMallSpu> spus) {
        Set<Long> catIds = new HashSet<>();
        for (ExtMallSpu spu : spus) {
            if (spu.getCategoryId() != null) {
                catIds.add(spu.getCategoryId());
            }
        }
        if (catIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<ExtMallCategory> categories = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectList(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .select(ExtMallCategory::getId, ExtMallCategory::getCategoryName)
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .in(ExtMallCategory::getId, catIds)
        ));
        if (CollectionUtils.isEmpty(categories)) {
            return Collections.emptyMap();
        }
        Map<Long, String> result = new HashMap<>(categories.size());
        for (ExtMallCategory cat : categories) {
            result.put(cat.getId(), cat.getCategoryName());
        }
        return result;
    }

    private Map<Long, Integer> loadTotalStocks(long tenantId, List<ExtMallSpu> spus) {
        List<Long> spuIds = spus.stream().map(ExtMallSpu::getId).toList();
        if (spuIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<ExtMallSku> skus = TenantContextHolder.runWithTenant(tenantId, () -> skuMapper.selectList(
                Wrappers.<ExtMallSku>lambdaQuery()
                        .select(ExtMallSku::getSpuId, ExtMallSku::getStock, ExtMallSku::getStatus)
                        .eq(ExtMallSku::getTenantId, tenantId)
                        .in(ExtMallSku::getSpuId, spuIds)
        ));
        if (CollectionUtils.isEmpty(skus)) {
            return Collections.emptyMap();
        }
        Map<Long, Integer> result = new HashMap<>();
        for (ExtMallSku sku : skus) {
            if (!CommonStatusEnum.NORMAL.getCode().equals(sku.getStatus())) {
                continue;
            }
            int stock = sku.getStock() != null ? sku.getStock() : 0;
            result.merge(sku.getSpuId(), stock, Integer::sum);
        }
        return result;
    }

    private MallProductDetailVO buildDetailVO(long tenantId, ExtMallSpu spu) {
        ExtMallCategory category = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectOne(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .select(ExtMallCategory::getId, ExtMallCategory::getCategoryName)
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getId, spu.getCategoryId())
        ));
        List<ExtMallSku> skus = listSkusBySpuId(tenantId, spu.getId());
        List<String> sliderKeys = productJsonCodec.decodeStringList(spu.getSliderImagesJson());
        List<String> sliderUrls = sliderKeys.stream().map(mediaUrlResolver::resolvePublicUrl).toList();
        List<MallDetailBlockDTO> blockDTOs = productJsonCodec.decodeDetailBlocks(spu.getDetailBlocksJson());
        List<MallDetailBlockVO> blockVOs = blockDTOs.stream().map(this::toDetailBlockVO).toList();
        return MallProductDetailVO.builder()
                .id(spu.getId())
                .spuCode(spu.getSpuCode())
                .spuName(spu.getSpuName())
                .subtitle(spu.getSubtitle())
                .categoryId(spu.getCategoryId())
                .categoryName(category != null ? category.getCategoryName() : "")
                .specMode(spu.getSpecMode())
                .specSchema(productJsonCodec.decodeSpecSchema(spu.getSpecSchemaJson()))
                .coverKey(spu.getCoverUrl())
                .coverUrl(mediaUrlResolver.resolvePublicUrl(spu.getCoverUrl()))
                .sliderImageKeys(sliderKeys)
                .sliderImages(sliderUrls)
                .detailBlocks(blockVOs)
                .minPrice(spu.getMinPrice())
                .maxPrice(spu.getMaxPrice())
                .salesCount(spu.getSalesCount())
                .isRecommended(spu.getIsRecommended())
                .saleStatus(spu.getSaleStatus())
                .sort(spu.getSort())
                .skus(skus.stream().map(this::toSkuVO).toList())
                .createTime(spu.getCreateTime())
                .updateTime(spu.getUpdateTime())
                .build();
    }

    private MallProductPageItemVO toPageItemVO(ExtMallSpu spu, String categoryName, int totalStock) {
        return MallProductPageItemVO.builder()
                .id(spu.getId())
                .spuCode(spu.getSpuCode())
                .spuName(spu.getSpuName())
                .subtitle(spu.getSubtitle())
                .categoryId(spu.getCategoryId())
                .categoryName(categoryName)
                .specMode(spu.getSpecMode())
                .coverKey(spu.getCoverUrl())
                .coverUrl(mediaUrlResolver.resolvePublicUrl(spu.getCoverUrl()))
                .minPrice(spu.getMinPrice())
                .maxPrice(spu.getMaxPrice())
                .totalStock(totalStock)
                .salesCount(spu.getSalesCount())
                .isRecommended(spu.getIsRecommended())
                .saleStatus(spu.getSaleStatus())
                .sort(spu.getSort())
                .createTime(spu.getCreateTime())
                .updateTime(spu.getUpdateTime())
                .build();
    }

    private MallDetailBlockVO toDetailBlockVO(MallDetailBlockDTO dto) {
        return MallDetailBlockVO.builder()
                .type(dto.getType())
                .content(dto.getContent())
                .imageKey(dto.getImageUrl())
                .imageUrl(mediaUrlResolver.resolvePublicUrl(dto.getImageUrl()))
                .caption(dto.getCaption())
                .build();
    }

    private MallSkuVO toSkuVO(ExtMallSku sku) {
        return MallSkuVO.builder()
                .id(sku.getId())
                .spuId(sku.getSpuId())
                .skuCode(sku.getSkuCode())
                .specLabel(sku.getSpecLabel())
                .specValues(productJsonCodec.decodeSpecValues(sku.getSpecValuesJson()))
                .price(sku.getPrice())
                .marketPrice(sku.getMarketPrice())
                .stock(sku.getStock())
                .soldCount(sku.getSoldCount())
                .imageKey(sku.getImageUrl())
                .imageUrl(mediaUrlResolver.resolvePublicUrl(sku.getImageUrl()))
                .status(sku.getStatus())
                .build();
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private static MallSpecMode requireSpecMode(String raw) {
        MallSpecMode mode = MallSpecMode.fromCode(raw);
        if (mode == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "规格模式仅支持 SINGLE 或 MULTI");
        }
        return mode;
    }

    private static MallSaleStatus requireSaleStatus(String raw) {
        MallSaleStatus status = MallSaleStatus.fromCode(raw);
        if (status == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "上架状态仅支持 DRAFT、ON_SALE、OFF_SALE");
        }
        return status;
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static BusinessException translateDuplicateKey(DuplicateKeyException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage().toLowerCase(Locale.ROOT) : "";
        if (msg.contains("sku")) {
            return new BusinessException(ExtMallResultCode.SKU_CODE_DUPLICATE);
        }
        return new BusinessException(ExtMallResultCode.PRODUCT_CODE_DUPLICATE);
    }

    private record PreparedSku(
            ExtMallSku existingSku,
            String skuCode,
            MallProductJsonCodec.NormalizedSkuSpec spec,
            BigDecimal price,
            BigDecimal marketPrice,
            int initialStock,
            String imageKey,
            int status
    ) {
    }

    private record PriceRange(BigDecimal minPrice, BigDecimal maxPrice) {
    }
}
