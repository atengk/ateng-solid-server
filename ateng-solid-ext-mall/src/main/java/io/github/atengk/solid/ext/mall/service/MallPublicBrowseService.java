package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.mall.entity.ExtMallBanner;
import io.github.atengk.solid.ext.mall.entity.ExtMallCategory;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallBannerLinkType;
import io.github.atengk.solid.ext.mall.enums.MallProductSort;
import io.github.atengk.solid.ext.mall.enums.MallSaleStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallBannerMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCategoryMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.request.MallDetailBlockDTO;
import io.github.atengk.solid.ext.mall.request.MallPublicProductPageQuery;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallProductJsonCodec;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallDetailBlockVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicBannerVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicCategoryTreeVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicHomeVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicProductCardVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicProductDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicSkuVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * C 端游客与已登录会员共用的公开只读浏览服务。
 * <p>
 * 全方法强制校验 {@code member + mall} 双套餐门禁（缺失抛 {@code 128001}），首页轮播指向失效/下架目标时自动降级为
 * {@code linkType = "NONE"} 保障首屏可用性。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallPublicBrowseService {

    private static final int HOME_RECOMMENDED_LIMIT = 20;

    private final ExtMallBannerMapper bannerMapper;
    private final ExtMallCategoryMapper categoryMapper;
    private final ExtMallSpuMapper spuMapper;
    private final ExtMallSkuMapper skuMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaUrlResolver mediaUrlResolver;
    private final MallProductJsonCodec productJsonCodec;

    /**
     * 获取公开首页聚合数据（启用轮播 + 精选一级分类 + 推荐在售商品）。
     *
     * @param tenantHeader 可选请求头 {@code X-Tenant-Id}
     * @return 首页聚合视图
     */
    public MallPublicHomeVO getHome(String tenantHeader) {
        long tenantId = tenantGuardSupport.resolvePublicTenantId(tenantHeader);
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            List<MallPublicBannerVO> banners = loadDegradedBanners(tenantId);
            List<MallPublicCategoryTreeVO> featuredCategories = loadFeaturedCategories(tenantId);
            List<ExtMallSpu> recommendedSpus = spuMapper.selectList(
                    Wrappers.<ExtMallSpu>lambdaQuery()
                            .eq(ExtMallSpu::getTenantId, tenantId)
                            .eq(ExtMallSpu::getSaleStatus, MallSaleStatus.ON_SALE.getCode())
                            .eq(ExtMallSpu::getIsRecommended, 1)
                            .orderByAsc(ExtMallSpu::getSort)
                            .orderByDesc(ExtMallSpu::getId)
                            .last("LIMIT " + HOME_RECOMMENDED_LIMIT)
            );
            List<MallPublicProductCardVO> recommendedProducts = CollectionUtils.isEmpty(recommendedSpus)
                    ? Collections.emptyList()
                    : recommendedSpus.stream().map(this::toProductCardVO).toList();
            return MallPublicHomeVO.builder()
                    .banners(banners)
                    .featuredCategories(featuredCategories)
                    .recommendedProducts(recommendedProducts)
                    .build();
        });
    }

    /**
     * 获取启用态两级商品分类树（父分类停用时子分类同步过滤）。
     *
     * @param tenantHeader 可选请求头 {@code X-Tenant-Id}
     * @return 分类树列表
     */
    public List<MallPublicCategoryTreeVO> getCategoryTree(String tenantHeader) {
        long tenantId = tenantGuardSupport.resolvePublicTenantId(tenantHeader);
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            List<ExtMallCategory> rows = categoryMapper.selectList(
                    Wrappers.<ExtMallCategory>lambdaQuery()
                            .eq(ExtMallCategory::getTenantId, tenantId)
                            .eq(ExtMallCategory::getStatus, CommonStatusEnum.NORMAL.getCode())
                            .orderByAsc(ExtMallCategory::getSort)
                            .orderByAsc(ExtMallCategory::getId)
            );
            if (CollectionUtils.isEmpty(rows)) {
                return Collections.emptyList();
            }
            Map<Long, MallPublicCategoryTreeVO> rootMap = new LinkedHashMap<>();
            List<ExtMallCategory> children = new ArrayList<>();
            for (ExtMallCategory row : rows) {
                long parentId = row.getParentId() != null ? row.getParentId() : 0L;
                if (parentId == 0L) {
                    rootMap.put(row.getId(), toCategoryTreeVO(row));
                } else {
                    children.add(row);
                }
            }
            for (ExtMallCategory child : children) {
                MallPublicCategoryTreeVO parent = rootMap.get(child.getParentId());
                if (parent != null) {
                    parent.getChildren().add(toCategoryTreeVO(child));
                }
            }
            return new ArrayList<>(rootMap.values());
        });
    }

    /**
     * 分页查询在售公开商品列表（仅返回 {@code ON_SALE}）。
     *
     * @param tenantHeader 可选请求头 {@code X-Tenant-Id}
     * @param query        分页筛选排序参数
     * @return 标准分页结果
     */
    public PageResult<MallPublicProductCardVO> pageProducts(String tenantHeader, MallPublicProductPageQuery query) {
        long tenantId = tenantGuardSupport.resolvePublicTenantId(tenantHeader);
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            LambdaQueryWrapper<ExtMallSpu> wrapper = Wrappers.<ExtMallSpu>lambdaQuery()
                    .eq(ExtMallSpu::getTenantId, tenantId)
                    .eq(ExtMallSpu::getSaleStatus, MallSaleStatus.ON_SALE.getCode());
            if (query != null) {
                if (StringUtils.hasText(query.getKeyword())) {
                    String kw = query.getKeyword().trim();
                    wrapper.and(w -> w.like(ExtMallSpu::getSpuName, kw).or().like(ExtMallSpu::getSubtitle, kw));
                }
                if (query.getCategoryId() != null) {
                    List<Long> catIds = resolveEnabledCategoryIds(tenantId, query.getCategoryId());
                    wrapper.in(ExtMallSpu::getCategoryId, catIds);
                }
            }
            applySort(wrapper, query != null ? MallProductSort.fromCodeOrDefault(query.getSort()) : MallProductSort.DEFAULT);
            Page<ExtMallSpu> page = spuMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
            List<MallPublicProductCardVO> records = CollectionUtils.isEmpty(page.getRecords())
                    ? Collections.emptyList()
                    : page.getRecords().stream().map(this::toProductCardVO).toList();
            return PageResult.of(records, page.getTotal(), pageNum, pageSize);
        });
    }

    /**
     * 获取公开在售商品详情（含解析后的图片地址与启用态 SKU 实时库存）。
     *
     * @param tenantHeader 可选请求头 {@code X-Tenant-Id}
     * @param id           商品 SPU 主键
     * @return 商品详情视图
     */
    public MallPublicProductDetailVO getProductDetail(String tenantHeader, Long id) {
        long tenantId = tenantGuardSupport.resolvePublicTenantId(tenantHeader);
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallSpu spu = requireOnSaleSpu(tenantId, id);
            List<MallPublicSkuVO> skus = loadEnabledSkus(tenantId, spu.getId());
            int totalStock = skus.stream()
                    .mapToInt(sku -> sku.getStock() != null ? sku.getStock() : 0)
                    .sum();
            List<String> sliderImages = productJsonCodec.decodeStringList(spu.getSliderImagesJson()).stream()
                    .map(mediaUrlResolver::resolvePublicUrl)
                    .toList();
            List<MallDetailBlockVO> detailBlocks = productJsonCodec.decodeDetailBlocks(spu.getDetailBlocksJson()).stream()
                    .map(this::toDetailBlockVO)
                    .toList();
            return MallPublicProductDetailVO.builder()
                    .id(spu.getId())
                    .spuCode(spu.getSpuCode())
                    .spuName(spu.getSpuName())
                    .subtitle(spu.getSubtitle())
                    .categoryId(spu.getCategoryId())
                    .specMode(spu.getSpecMode())
                    .specSchema(productJsonCodec.decodeSpecSchema(spu.getSpecSchemaJson()))
                    .coverUrl(mediaUrlResolver.resolvePublicUrl(spu.getCoverUrl()))
                    .sliderImages(sliderImages)
                    .detailBlocks(detailBlocks)
                    .minPrice(spu.getMinPrice())
                    .maxPrice(spu.getMaxPrice())
                    .totalStock(totalStock)
                    .salesCount(spu.getSalesCount())
                    .skus(skus)
                    .build();
        });
    }

    /**
     * 获取在售商品启用态 SKU 实时价格与库存列表。
     *
     * @param tenantHeader 可选请求头 {@code X-Tenant-Id}
     * @param id           商品 SPU 主键
     * @return SKU 实时列表
     */
    public List<MallPublicSkuVO> listProductSkus(String tenantHeader, Long id) {
        long tenantId = tenantGuardSupport.resolvePublicTenantId(tenantHeader);
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallSpu spu = requireOnSaleSpu(tenantId, id);
            return loadEnabledSkus(tenantId, spu.getId());
        });
    }

    private List<MallPublicBannerVO> loadDegradedBanners(long tenantId) {
        List<ExtMallBanner> banners = bannerMapper.selectList(
                Wrappers.<ExtMallBanner>lambdaQuery()
                        .eq(ExtMallBanner::getTenantId, tenantId)
                        .eq(ExtMallBanner::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByAsc(ExtMallBanner::getSort)
                        .orderByDesc(ExtMallBanner::getId)
        );
        if (CollectionUtils.isEmpty(banners)) {
            return Collections.emptyList();
        }
        Set<Long> productTargetIds = new HashSet<>();
        Set<Long> categoryTargetIds = new HashSet<>();
        for (ExtMallBanner banner : banners) {
            MallBannerLinkType type = MallBannerLinkType.fromCode(banner.getLinkType());
            Long targetId = parseLongOrNull(banner.getLinkTarget());
            if (targetId == null) {
                continue;
            }
            if (type == MallBannerLinkType.PRODUCT) {
                productTargetIds.add(targetId);
            } else if (type == MallBannerLinkType.CATEGORY) {
                categoryTargetIds.add(targetId);
            }
        }
        Set<Long> validProductIds = loadOnSaleSpuIds(tenantId, productTargetIds);
        Set<Long> validCategoryIds = loadEnabledCategoryIds(tenantId, categoryTargetIds);
        List<MallPublicBannerVO> result = new ArrayList<>(banners.size());
        for (ExtMallBanner banner : banners) {
            MallBannerLinkType type = MallBannerLinkType.fromCode(banner.getLinkType());
            Long targetId = parseLongOrNull(banner.getLinkTarget());
            String effectiveType = MallBannerLinkType.NONE.getCode();
            String effectiveTarget = null;
            if (type == MallBannerLinkType.PRODUCT && targetId != null && validProductIds.contains(targetId)) {
                effectiveType = MallBannerLinkType.PRODUCT.getCode();
                effectiveTarget = String.valueOf(targetId);
            } else if (type == MallBannerLinkType.CATEGORY && targetId != null && validCategoryIds.contains(targetId)) {
                effectiveType = MallBannerLinkType.CATEGORY.getCode();
                effectiveTarget = String.valueOf(targetId);
            }
            result.add(MallPublicBannerVO.builder()
                    .id(banner.getId())
                    .title(banner.getTitle())
                    .imageUrl(mediaUrlResolver.resolvePublicUrl(banner.getImageUrl()))
                    .linkType(effectiveType)
                    .linkTarget(effectiveTarget)
                    .sort(banner.getSort())
                    .build());
        }
        return result;
    }

    private Set<Long> loadOnSaleSpuIds(long tenantId, Set<Long> ids) {
        if (ids.isEmpty()) {
            return Collections.emptySet();
        }
        List<ExtMallSpu> rows = spuMapper.selectList(
                Wrappers.<ExtMallSpu>lambdaQuery()
                        .select(ExtMallSpu::getId)
                        .eq(ExtMallSpu::getTenantId, tenantId)
                        .eq(ExtMallSpu::getSaleStatus, MallSaleStatus.ON_SALE.getCode())
                        .in(ExtMallSpu::getId, ids)
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptySet();
        }
        Set<Long> result = new HashSet<>(rows.size());
        for (ExtMallSpu spu : rows) {
            result.add(spu.getId());
        }
        return result;
    }

    private Set<Long> loadEnabledCategoryIds(long tenantId, Set<Long> ids) {
        if (ids.isEmpty()) {
            return Collections.emptySet();
        }
        List<ExtMallCategory> rows = categoryMapper.selectList(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .select(ExtMallCategory::getId)
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .in(ExtMallCategory::getId, ids)
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptySet();
        }
        Set<Long> result = new HashSet<>(rows.size());
        for (ExtMallCategory category : rows) {
            result.add(category.getId());
        }
        return result;
    }

    private List<MallPublicCategoryTreeVO> loadFeaturedCategories(long tenantId) {
        List<ExtMallCategory> rows = categoryMapper.selectList(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getParentId, 0L)
                        .eq(ExtMallCategory::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByAsc(ExtMallCategory::getSort)
                        .orderByAsc(ExtMallCategory::getId)
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        return rows.stream().map(this::toCategoryTreeVO).toList();
    }

    private List<Long> resolveEnabledCategoryIds(long tenantId, Long categoryId) {
        List<ExtMallCategory> children = categoryMapper.selectList(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .select(ExtMallCategory::getId)
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getParentId, categoryId)
                        .eq(ExtMallCategory::getStatus, CommonStatusEnum.NORMAL.getCode())
        );
        List<Long> ids = new ArrayList<>();
        ids.add(categoryId);
        if (!CollectionUtils.isEmpty(children)) {
            for (ExtMallCategory child : children) {
                ids.add(child.getId());
            }
        }
        return ids;
    }

    private ExtMallSpu requireOnSaleSpu(long tenantId, Long id) {
        ExtMallSpu spu = spuMapper.selectOne(
                Wrappers.<ExtMallSpu>lambdaQuery()
                        .eq(ExtMallSpu::getTenantId, tenantId)
                        .eq(ExtMallSpu::getId, id)
        );
        if (spu == null) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_NOT_FOUND);
        }
        if (!MallSaleStatus.ON_SALE.getCode().equals(spu.getSaleStatus())) {
            throw new BusinessException(ExtMallResultCode.PRODUCT_NOT_ON_SALE);
        }
        return spu;
    }

    private List<MallPublicSkuVO> loadEnabledSkus(long tenantId, Long spuId) {
        List<ExtMallSku> skus = skuMapper.selectList(
                Wrappers.<ExtMallSku>lambdaQuery()
                        .eq(ExtMallSku::getTenantId, tenantId)
                        .eq(ExtMallSku::getSpuId, spuId)
                        .eq(ExtMallSku::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByAsc(ExtMallSku::getId)
        );
        if (CollectionUtils.isEmpty(skus)) {
            return Collections.emptyList();
        }
        return skus.stream().map(this::toPublicSkuVO).toList();
    }

    private static void applySort(LambdaQueryWrapper<ExtMallSpu> wrapper, MallProductSort sort) {
        switch (sort) {
            case SALES_DESC -> wrapper.orderByDesc(ExtMallSpu::getSalesCount).orderByDesc(ExtMallSpu::getId);
            case PRICE_ASC -> wrapper.orderByAsc(ExtMallSpu::getMinPrice).orderByDesc(ExtMallSpu::getId);
            case PRICE_DESC -> wrapper.orderByDesc(ExtMallSpu::getMinPrice).orderByDesc(ExtMallSpu::getId);
            default -> wrapper.orderByAsc(ExtMallSpu::getSort).orderByDesc(ExtMallSpu::getId);
        }
    }

    private MallPublicCategoryTreeVO toCategoryTreeVO(ExtMallCategory row) {
        return MallPublicCategoryTreeVO.builder()
                .id(row.getId())
                .parentId(row.getParentId() != null ? row.getParentId() : 0L)
                .categoryName(row.getCategoryName())
                .iconUrl(mediaUrlResolver.resolvePublicUrl(row.getIconUrl()))
                .sort(row.getSort())
                .children(new ArrayList<>())
                .build();
    }

    private MallPublicProductCardVO toProductCardVO(ExtMallSpu spu) {
        return MallPublicProductCardVO.builder()
                .id(spu.getId())
                .spuCode(spu.getSpuCode())
                .spuName(spu.getSpuName())
                .subtitle(spu.getSubtitle())
                .categoryId(spu.getCategoryId())
                .coverUrl(mediaUrlResolver.resolvePublicUrl(spu.getCoverUrl()))
                .minPrice(spu.getMinPrice())
                .maxPrice(spu.getMaxPrice())
                .salesCount(spu.getSalesCount())
                .isRecommended(spu.getIsRecommended())
                .build();
    }

    private MallPublicSkuVO toPublicSkuVO(ExtMallSku sku) {
        return MallPublicSkuVO.builder()
                .id(sku.getId())
                .skuCode(sku.getSkuCode())
                .specLabel(sku.getSpecLabel())
                .specValues(productJsonCodec.decodeSpecValues(sku.getSpecValuesJson()))
                .price(sku.getPrice())
                .marketPrice(sku.getMarketPrice())
                .stock(sku.getStock())
                .soldCount(sku.getSoldCount())
                .imageUrl(mediaUrlResolver.resolvePublicUrl(sku.getImageUrl()))
                .status(sku.getStatus())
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

    private static Long parseLongOrNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
