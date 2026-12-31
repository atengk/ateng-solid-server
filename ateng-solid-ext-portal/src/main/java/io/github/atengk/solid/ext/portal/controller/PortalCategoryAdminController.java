package io.github.atengk.solid.ext.portal.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.xss.annotation.XssIgnore;
import io.github.atengk.solid.ext.portal.request.PortalCategorySaveRequest;
import io.github.atengk.solid.ext.portal.service.PortalCategoryAdminService;
import io.github.atengk.solid.ext.portal.vo.PortalCategoryVO;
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
 * 门户内容分类与多级帮助文档目录树管理端控制器（路由前缀：{@code /admin/ext/portal/categories}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/admin/ext/portal/categories")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalCategoryAdminController {

    private final PortalCategoryAdminService categoryAdminService;

    /**
     * 查询门户分类列表或递归目录树。
     *
     * @param entryType 可选归属域类型（{@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}/{@code DOC}/{@code DOWNLOAD}）
     * @param tree      是否以树形结构返回（默认 {@code true}）
     * @return 分类列表或树
     */
    @SaCheckPermission(value = {
            "ext:portal:category:manage",
            "ext:portal:entry:list",
            "ext:portal:doc:list",
            "ext:portal:download:list"
    }, mode = SaMode.OR)
    @GetMapping
    public Result<List<PortalCategoryVO>> listCategories(
            @RequestParam(value = "entryType", required = false) String entryType,
            @RequestParam(value = "tree", defaultValue = "true") boolean tree
    ) {
        return Result.success(categoryAdminService.listCategories(entryType, tree));
    }

    /**
     * 新增内容分类或帮助文档目录节点。
     *
     * @param request 分类保存参数
     * @return 新增后的分类视图
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:category:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "新增门户内容分类")
    @PostMapping
    public Result<PortalCategoryVO> createCategory(@Valid @RequestBody PortalCategorySaveRequest request) {
        return Result.success(categoryAdminService.createCategory(request));
    }

    /**
     * 更新内容分类或帮助文档目录节点。
     *
     * @param id      分类主键
     * @param request 分类保存参数
     * @return 更新后的分类视图
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:category:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "更新门户内容分类")
    @PutMapping("/{id}")
    public Result<PortalCategoryVO> updateCategory(
            @PathVariable Long id,
            @Valid @RequestBody PortalCategorySaveRequest request
    ) {
        return Result.success(categoryAdminService.updateCategory(id, request));
    }

    /**
     * 删除分类（存在子分类、关联未删内容条目或公开下载资料时硬拦截返回 {@code 131008}）。
     *
     * @param id 分类主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:category:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.DELETE, description = "删除门户内容分类")
    @DeleteMapping("/{id}")
    public Result<Void> deleteCategory(@PathVariable Long id) {
        categoryAdminService.deleteCategory(id);
        return Result.success();
    }
}
