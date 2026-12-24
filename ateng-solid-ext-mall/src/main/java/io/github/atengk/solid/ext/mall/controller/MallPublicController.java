package io.github.atengk.solid.ext.mall.controller;

import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.mall.request.MallPublicProductPageQuery;
import io.github.atengk.solid.ext.mall.service.MallPublicBrowseService;
import io.github.atengk.solid.ext.mall.vo.MallPublicCategoryTreeVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicHomeVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicProductCardVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicProductDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallPublicSkuVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * C 端游客与会员共用的商城公开只读浏览控制器（路由前缀：{@code /app/mall/public}）。
 * <p>
 * 严禁在类级标注 {@code @Anonymous}，须逐方法显式声明 {@code @Anonymous}；
 * 全控制器严禁挂载 {@code @OperateLog}，确保 C 端浏览流量零污染 {@code sys_oper_log}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/app/mall/public")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallPublicController {

    private final MallPublicBrowseService publicBrowseService;

    /**
     * 获取公开首页聚合数据（轮播、精选分类、推荐商品；失效轮播目标自动降级为 {@code NONE}）。
     *
     * @param tenantHeader 匿名态可选租户请求头 {@code X-Tenant-Id}
     * @return 首页聚合视图
     */
    @Anonymous
    @GetMapping("/home")
    public Result<MallPublicHomeVO> home(
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader
    ) {
        return Result.success(publicBrowseService.getHome(tenantHeader));
    }

    /**
     * 获取启用态两级商品分类树。
     *
     * @param tenantHeader 匿名态可选租户请求头 {@code X-Tenant-Id}
     * @return 分类树列表
     */
    @Anonymous
    @GetMapping("/categories/tree")
    public Result<List<MallPublicCategoryTreeVO>> categoryTree(
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader
    ) {
        return Result.success(publicBrowseService.getCategoryTree(tenantHeader));
    }

    /**
     * 分页查询在售公开商品列表。
     *
     * @param tenantHeader 匿名态可选租户请求头 {@code X-Tenant-Id}
     * @param query        分页筛选排序参数
     * @return 标准分页结果
     */
    @Anonymous
    @GetMapping("/products/page")
    public Result<PageResult<MallPublicProductCardVO>> productPage(
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            @Valid MallPublicProductPageQuery query
    ) {
        return Result.success(publicBrowseService.pageProducts(tenantHeader, query));
    }

    /**
     * 获取在售商品详情及实时启用 SKU 列表。
     *
     * @param tenantHeader 匿名态可选租户请求头 {@code X-Tenant-Id}
     * @param id           商品 SPU 主键
     * @return 商品详情视图
     */
    @Anonymous
    @GetMapping("/products/{id:\\d+}")
    public Result<MallPublicProductDetailVO> productDetail(
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            @PathVariable Long id
    ) {
        return Result.success(publicBrowseService.getProductDetail(tenantHeader, id));
    }

    /**
     * 获取在售商品启用态 SKU 实时价格与库存列表。
     *
     * @param tenantHeader 匿名态可选租户请求头 {@code X-Tenant-Id}
     * @param id           商品 SPU 主键
     * @return 实时 SKU 列表
     */
    @Anonymous
    @GetMapping("/products/{id:\\d+}/skus")
    public Result<List<MallPublicSkuVO>> productSkus(
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            @PathVariable Long id
    ) {
        return Result.success(publicBrowseService.listProductSkus(tenantHeader, id));
    }
}
