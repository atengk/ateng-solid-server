package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.mall.request.MallProductPageQuery;
import io.github.atengk.solid.ext.mall.request.MallProductSaveRequest;
import io.github.atengk.solid.ext.mall.request.MallProductStatusRequest;
import io.github.atengk.solid.ext.mall.request.MallSkuStockAdjustRequest;
import io.github.atengk.solid.ext.mall.service.MallProductAdminService;
import io.github.atengk.solid.ext.mall.vo.MallProductDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallProductPageItemVO;
import io.github.atengk.solid.ext.mall.vo.MallSkuVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台商品 SPU 与 SKU 聚合管理控制器（路由前缀：{@code /admin/ext/mall/products}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/admin/ext/mall/products")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallProductAdminController {

    private final MallProductAdminService productAdminService;

    /**
     * 分页查询后台商品列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:mall:product:list")
    @GetMapping("/page")
    public Result<PageResult<MallProductPageItemVO>> page(@Valid MallProductPageQuery query) {
        return Result.success(productAdminService.pageProducts(query));
    }

    /**
     * 查询商品完整聚合详情（含全量 SKU 与纯结构化详情图文块）。
     *
     * @param id 商品 SPU 主键
     * @return 商品详情视图
     */
    @SaCheckPermission("ext:mall:product:list")
    @GetMapping("/{id:\\d+}")
    public Result<MallProductDetailVO> detail(@PathVariable Long id) {
        return Result.success(productAdminService.getProductDetail(id));
    }

    /**
     * 单事务聚合新增商品 SPU 与 SKU。
     *
     * @param request 聚合新增参数
     * @return 新建后的商品详情视图
     */
    @SaCheckPermission("ext:mall:product:create")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.INSERT, description = "新增商城商品")
    @PostMapping
    public Result<MallProductDetailVO> create(@Valid @RequestBody MallProductSaveRequest request) {
        return Result.success(productAdminService.createProduct(request));
    }

    /**
     * 单事务差量编辑商品 SPU 与 SKU（保留既有 SKU 历史库存与销量）。
     *
     * @param id      商品 SPU 主键
     * @param request 聚合编辑参数
     * @return 更新后的商品详情视图
     */
    @SaCheckPermission("ext:mall:product:update")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "编辑商城商品")
    @PutMapping("/{id:\\d+}")
    public Result<MallProductDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MallProductSaveRequest request
    ) {
        return Result.success(productAdminService.updateProduct(id, request));
    }

    /**
     * 快捷切换商品上下架状态。
     *
     * @param id      商品 SPU 主键
     * @param request 目标上架状态
     * @return 更新后的商品详情视图
     */
    @SaCheckPermission("ext:mall:product:status")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "切换商城商品上下架状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<MallProductDetailVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody MallProductStatusRequest request
    ) {
        return Result.success(productAdminService.updateProductStatus(id, request));
    }

    /**
     * 快捷调整指定 SKU 库存。
     *
     * @param id      商品 SPU 主键
     * @param skuId   规格 SKU 主键
     * @param request 调库存参数
     * @return 调整后的 SKU 视图
     */
    @SaCheckPermission("ext:mall:product:stock")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "快捷调整商品规格库存")
    @PutMapping("/{id:\\d+}/skus/{skuId:\\d+}/stock")
    public Result<MallSkuVO> adjustSkuStock(
            @PathVariable Long id,
            @PathVariable Long skuId,
            @Valid @RequestBody MallSkuStockAdjustRequest request
    ) {
        return Result.success(productAdminService.adjustSkuStock(id, skuId, request));
    }

    /**
     * 逻辑删除商品（上架中或存在在途订单/售后时禁删返回 {@code 128011}）。
     *
     * @param id 商品 SPU 主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:mall:product:delete")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.DELETE, description = "删除商城商品")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        productAdminService.deleteProduct(id);
        return Result.success();
    }
}
