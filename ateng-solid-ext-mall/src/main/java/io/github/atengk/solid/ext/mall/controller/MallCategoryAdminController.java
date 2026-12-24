package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.mall.request.MallCategorySaveRequest;
import io.github.atengk.solid.ext.mall.request.MallStatusUpdateRequest;
import io.github.atengk.solid.ext.mall.service.MallCategoryAdminService;
import io.github.atengk.solid.ext.mall.vo.MallCategoryTreeVO;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 后台两级商品分类管理控制器（路由前缀：{@code /admin/ext/mall/categories}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/admin/ext/mall/categories")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallCategoryAdminController {

    private final MallCategoryAdminService categoryAdminService;

    /**
     * 查询两级商品分类树。
     *
     * @param status 可选状态筛选（0启用 1停用）
     * @return 分类树列表
     */
    @SaCheckPermission("ext:mall:category:list")
    @GetMapping("/tree")
    public Result<List<MallCategoryTreeVO>> tree(@RequestParam(value = "status", required = false) Integer status) {
        return Result.success(categoryAdminService.listCategoryTree(status));
    }

    /**
     * 新增商品分类。
     *
     * @param request 新增参数
     * @return 新增节点视图
     */
    @SaCheckPermission("ext:mall:category:create")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.INSERT, description = "新增商品分类")
    @PostMapping
    public Result<MallCategoryTreeVO> create(@Valid @RequestBody MallCategorySaveRequest request) {
        return Result.success(categoryAdminService.createCategory(request));
    }

    /**
     * 编辑商品分类。
     *
     * @param id      分类主键
     * @param request 编辑参数
     * @return 更新后节点视图
     */
    @SaCheckPermission("ext:mall:category:update")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "编辑商品分类")
    @PutMapping("/{id:\\d+}")
    public Result<MallCategoryTreeVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MallCategorySaveRequest request
    ) {
        return Result.success(categoryAdminService.updateCategory(id, request));
    }

    /**
     * 切换商品分类启停状态。
     *
     * @param id      分类主键
     * @param request 状态参数
     * @return 更新后节点视图
     */
    @SaCheckPermission("ext:mall:category:update")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "切换商品分类启停状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<MallCategoryTreeVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody MallStatusUpdateRequest request
    ) {
        return Result.success(categoryAdminService.updateCategoryStatus(id, request));
    }

    /**
     * 删除商品分类（存在子分类或商品时禁删返回 {@code 128007}）。
     *
     * @param id 分类主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:mall:category:delete")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.DELETE, description = "删除商品分类")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        categoryAdminService.deleteCategory(id);
        return Result.success();
    }
}
