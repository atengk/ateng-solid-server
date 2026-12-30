package io.github.atengk.solid.ext.file.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.file.request.FileShareCreateRequest;
import io.github.atengk.solid.ext.file.request.FileSharePageQueryRequest;
import io.github.atengk.solid.ext.file.service.ExtFileShareService;
import io.github.atengk.solid.ext.file.vo.FileShareVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 受控文件外链分享管理控制器（同时承载个人空间 {@code /my/shares} 与管理台全租户治理 {@code /shares}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RestController
@RequestMapping("/admin/ext/file")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.file", name = "enabled", havingValue = "true")
public class ExtFileShareController {

    private final ExtFileShareService extFileShareService;

    // ==================== 个人空间外链自管（仅需 @SaCheckLogin） ====================

    /**
     * 个人空间为本人文件创建受控外链。
     *
     * @param request 外链创建参数
     * @return 创建成功的外链视图（含本人设置的提取码便于复制）
     */
    @SaCheckLogin
    @OperateLog(module = "个人快传", type = OperateTypeEnum.INSERT, description = "创建个人文件外链分享")
    @PostMapping("/my/shares")
    public Result<FileShareVO> createMyShare(@Valid @RequestBody FileShareCreateRequest request) {
        return Result.success(extFileShareService.createMyShare(request));
    }

    /**
     * 个人空间分页查询本人创建的受控外链列表。
     *
     * @param query 分页与筛选参数
     * @return 个人外链分页结果
     */
    @SaCheckLogin
    @GetMapping("/my/shares/page")
    public Result<PageResult<FileShareVO>> pageMyShares(@Valid FileSharePageQueryRequest query) {
        return Result.success(extFileShareService.pageMyShares(query));
    }

    /**
     * 个人空间撤销本人创建的受控外链。
     *
     * @param id 外链主键
     * @return 空成功响应
     */
    @SaCheckLogin
    @OperateLog(module = "个人快传", type = OperateTypeEnum.UPDATE, description = "撤销个人文件外链分享")
    @PutMapping("/my/shares/{id}/revoke")
    public Result<Void> revokeMyShare(@PathVariable Long id) {
        extFileShareService.revokeMyShare(id);
        return Result.success();
    }

    // ==================== 后台全租户外链治理（需 ext:file:share:manage） ====================

    /**
     * 管理台为当前工作租户下的任意有效文件创建受控外链。
     *
     * @param request 外链创建参数
     * @return 创建成功的外链视图
     */
    @SaCheckPermission("ext:file:share:manage")
    @OperateLog(module = "文件外链分享", type = OperateTypeEnum.INSERT, description = "创建文件外链分享")
    @PostMapping("/shares")
    public Result<FileShareVO> createAdminShare(@Valid @RequestBody FileShareCreateRequest request) {
        return Result.success(extFileShareService.createAdminShare(request));
    }

    /**
     * 管理台分页查询当前工作租户下全部受控外链（零明文提取码泄漏，仅透出 {@code hasExtractCode} 布尔态）。
     *
     * @param query 分页与筛选参数
     * @return 全租户外链治理分页结果
     */
    @SaCheckPermission("ext:file:share:manage")
    @GetMapping("/shares/page")
    public Result<PageResult<FileShareVO>> pageAdminShares(@Valid FileSharePageQueryRequest query) {
        return Result.success(extFileShareService.pageAdminShares(query));
    }

    /**
     * 管理台强制撤销当前工作租户下的指定受控外链。
     *
     * @param id 外链主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:file:share:manage")
    @OperateLog(module = "文件外链分享", type = OperateTypeEnum.UPDATE, description = "撤销文件外链分享")
    @PutMapping("/shares/{id}/revoke")
    public Result<Void> revokeAdminShare(@PathVariable Long id) {
        extFileShareService.revokeAdminShare(id);
        return Result.success();
    }
}
