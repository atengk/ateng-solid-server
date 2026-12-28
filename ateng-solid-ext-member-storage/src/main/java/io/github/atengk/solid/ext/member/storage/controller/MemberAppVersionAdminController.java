package io.github.atengk.solid.ext.member.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.member.storage.request.MemberAppVersionCreateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberAppVersionPageQuery;
import io.github.atengk.solid.ext.member.storage.request.MemberAppVersionUpdateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberStatusUpdateRequest;
import io.github.atengk.solid.ext.member.storage.service.MemberAppVersionAdminService;
import io.github.atengk.solid.ext.member.storage.vo.MemberAppVersionVO;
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
 * 后台 C 端原生 App 三态版本发布管理控制器（路由前缀：{@code /admin/ext/member/versions}，菜单 {@code 66300}，共 6 个端点）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@RestController
@RequestMapping("/admin/ext/member/versions")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
public class MemberAppVersionAdminController {

    private final MemberAppVersionAdminService versionAdminService;

    /**
     * 分页查询当前租户应用版本列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:member:version:list")
    @GetMapping("/page")
    public Result<PageResult<MemberAppVersionVO>> page(@Valid MemberAppVersionPageQuery query) {
        return Result.success(versionAdminService.pageVersions(query));
    }

    /**
     * 查询单条应用版本详情。
     *
     * @param id 版本主键
     * @return 版本视图
     */
    @SaCheckPermission("ext:member:version:list")
    @GetMapping("/{id:\\d+}")
    public Result<MemberAppVersionVO> detail(@PathVariable Long id) {
        return Result.success(versionAdminService.getVersionDetail(id));
    }

    /**
     * 新增原生 App 版本（默认草稿态，直接发布自动填充 {@code publishTime}）。
     *
     * @param request 新增参数
     * @return 创建后版本视图
     */
    @SaCheckPermission("ext:member:version:create")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.INSERT, description = "新增 App 版本")
    @PostMapping
    public Result<MemberAppVersionVO> create(@Valid @RequestBody MemberAppVersionCreateRequest request) {
        return Result.success(versionAdminService.createVersion(request));
    }

    /**
     * 编辑原生 App 版本记录。
     *
     * @param id      版本主键
     * @param request 编辑参数
     * @return 更新后版本视图
     */
    @SaCheckPermission("ext:member:version:update")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.UPDATE, description = "编辑 App 版本")
    @PutMapping("/{id:\\d+}")
    public Result<MemberAppVersionVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MemberAppVersionUpdateRequest request
    ) {
        return Result.success(versionAdminService.updateVersion(id, request));
    }

    /**
     * 切换版本发布或下线状态（发布态自动刷新 {@code publishTime}）。
     *
     * @param id      版本主键
     * @param request 状态参数
     * @return 更新后版本视图
     */
    @SaCheckPermission("ext:member:version:publish")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.UPDATE, description = "切换 App 版本发布状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<MemberAppVersionVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody MemberStatusUpdateRequest request
    ) {
        return Result.success(versionAdminService.updateVersionStatus(id, request));
    }

    /**
     * 逻辑删除草稿或下线态版本（已发布态禁止删除并抛 {@code 127029}）。
     *
     * @param id 版本主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:member:version:delete")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.DELETE, description = "删除 App 版本")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        versionAdminService.deleteVersion(id);
        return Result.success();
    }
}
