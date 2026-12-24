package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.mall.request.MallBannerPageQuery;
import io.github.atengk.solid.ext.mall.request.MallBannerSaveRequest;
import io.github.atengk.solid.ext.mall.request.MallStatusUpdateRequest;
import io.github.atengk.solid.ext.mall.service.MallBannerAdminService;
import io.github.atengk.solid.ext.mall.vo.MallBannerVO;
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
 * 后台首页轮播配置管理控制器（路由前缀：{@code /admin/ext/mall/banners}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/admin/ext/mall/banners")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallBannerAdminController {

    private final MallBannerAdminService bannerAdminService;

    /**
     * 分页查询首页轮播配置。
     *
     * @param query 分页筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:mall:banner:list")
    @GetMapping("/page")
    public Result<PageResult<MallBannerVO>> page(@Valid MallBannerPageQuery query) {
        return Result.success(bannerAdminService.pageBanners(query));
    }

    /**
     * 新增首页轮播配置。
     *
     * @param request 新增参数
     * @return 新增后的轮播视图
     */
    @SaCheckPermission("ext:mall:banner:create")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.INSERT, description = "新增首页轮播")
    @PostMapping
    public Result<MallBannerVO> create(@Valid @RequestBody MallBannerSaveRequest request) {
        return Result.success(bannerAdminService.createBanner(request));
    }

    /**
     * 编辑首页轮播配置。
     *
     * @param id      轮播主键
     * @param request 编辑参数
     * @return 更新后的轮播视图
     */
    @SaCheckPermission("ext:mall:banner:update")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "编辑首页轮播")
    @PutMapping("/{id:\\d+}")
    public Result<MallBannerVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MallBannerSaveRequest request
    ) {
        return Result.success(bannerAdminService.updateBanner(id, request));
    }

    /**
     * 切换首页轮播启停状态。
     *
     * @param id      轮播主键
     * @param request 状态参数
     * @return 更新后的轮播视图
     */
    @SaCheckPermission("ext:mall:banner:update")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "切换首页轮播启停状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<MallBannerVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody MallStatusUpdateRequest request
    ) {
        return Result.success(bannerAdminService.updateBannerStatus(id, request));
    }

    /**
     * 删除首页轮播配置。
     *
     * @param id 轮播主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:mall:banner:delete")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.DELETE, description = "删除首页轮播")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        bannerAdminService.deleteBanner(id);
        return Result.success();
    }
}
