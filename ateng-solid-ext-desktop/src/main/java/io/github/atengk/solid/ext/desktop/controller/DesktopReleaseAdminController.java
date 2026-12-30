package io.github.atengk.solid.ext.desktop.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.desktop.request.DesktopReleaseCreateRequest;
import io.github.atengk.solid.ext.desktop.request.DesktopReleasePageQuery;
import io.github.atengk.solid.ext.desktop.request.DesktopReleaseStatusRequest;
import io.github.atengk.solid.ext.desktop.request.DesktopReleaseUpdateRequest;
import io.github.atengk.solid.ext.desktop.service.DesktopReleaseService;
import io.github.atengk.solid.ext.desktop.vo.DesktopReleaseVO;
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
 * 平台桌面端版本发布管理控制器（路由前缀：{@code /admin/ext/desktop/releases}，菜单 {@code 68100} {@code platform_only=1}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RestController
@RequestMapping("/admin/ext/desktop/releases")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.desktop", name = "enabled", havingValue = "true")
public class DesktopReleaseAdminController {

    private final DesktopReleaseService releaseService;

    /**
     * 分页查询平台桌面端版本发布列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:desktop:release:list")
    @GetMapping("/page")
    public Result<PageResult<DesktopReleaseVO>> page(@Valid DesktopReleasePageQuery query) {
        return Result.success(releaseService.pageReleases(query));
    }

    /**
     * 查询单条桌面版本发布详情。
     *
     * @param id 版本主键
     * @return 版本发布视图
     */
    @SaCheckPermission("ext:desktop:release:list")
    @GetMapping("/{id:\\d+}")
    public Result<DesktopReleaseVO> detail(@PathVariable Long id) {
        return Result.success(releaseService.getReleaseDetail(id));
    }

    /**
     * 新增桌面版本发布记录（缺省草稿态，显式传 {@code status=0} 直接发布）。
     *
     * @param request 新增参数
     * @return 创建后版本视图
     */
    @SaCheckPermission("ext:desktop:release:create")
    @OperateLog(module = "桌面工作台", type = OperateTypeEnum.INSERT, description = "新增桌面版本发布")
    @PostMapping
    public Result<DesktopReleaseVO> create(@Valid @RequestBody DesktopReleaseCreateRequest request) {
        return Result.success(releaseService.createRelease(request));
    }

    /**
     * 编辑桌面版本发布记录。
     *
     * @param id      版本主键
     * @param request 编辑参数
     * @return 更新后版本视图
     */
    @SaCheckPermission("ext:desktop:release:update")
    @OperateLog(module = "桌面工作台", type = OperateTypeEnum.UPDATE, description = "编辑桌面版本发布")
    @PutMapping("/{id:\\d+}")
    public Result<DesktopReleaseVO> update(
            @PathVariable Long id,
            @Valid @RequestBody DesktopReleaseUpdateRequest request
    ) {
        return Result.success(releaseService.updateRelease(id, request));
    }

    /**
     * 切换桌面版本发布或下线状态。
     *
     * @param id      版本主键
     * @param request 目标状态参数
     * @return 更新后版本视图
     */
    @SaCheckPermission("ext:desktop:release:publish")
    @OperateLog(module = "桌面工作台", type = OperateTypeEnum.UPDATE, description = "切换桌面版本发布状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<DesktopReleaseVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody DesktopReleaseStatusRequest request
    ) {
        return Result.success(releaseService.updateReleaseStatus(id, request));
    }

    /**
     * 逻辑删除草稿或下线态桌面版本（已发布版本禁止直接删除并抛 {@code 129004}）。
     *
     * @param id 版本主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:desktop:release:delete")
    @OperateLog(module = "桌面工作台", type = OperateTypeEnum.DELETE, description = "删除桌面版本发布")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        releaseService.deleteRelease(id);
        return Result.success();
    }
}
