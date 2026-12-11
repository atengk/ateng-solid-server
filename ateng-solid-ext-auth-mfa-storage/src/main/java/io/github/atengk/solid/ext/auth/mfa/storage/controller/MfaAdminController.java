package io.github.atengk.solid.ext.auth.mfa.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaAdminPageQuery;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaAdminService;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaAdminPolicyVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaAdminRecordVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理台已启用 MFA 用户台账与紧急重置控制器（路由前缀：{@code /admin/ext/auth-mfa/admin}）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Validated
@RestController
@RequestMapping("/admin/ext/auth-mfa/admin")
@RequiredArgsConstructor
@SaCheckLogin
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-mfa", name = "enabled", havingValue = "true")
public class MfaAdminController {

    private final MfaAdminService mfaAdminService;

    /**
     * 获取当前全局生效的 MFA 强制策略只读摘要（供管理台页头徽标展示）。
     *
     * @return 全局 MFA 安全策略摘要
     */
    @SaCheckPermission("ext:auth-mfa:list")
    @GetMapping("/policy")
    public Result<MfaAdminPolicyVO> policy() {
        return Result.success(mfaAdminService.getAdminPolicy());
    }

    /**
     * 在当前工作租户下分页查询已启用 MFA 的用户台账列表。
     *
     * @param query 分页与可选关键词查询参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:auth-mfa:list")
    @GetMapping("/page")
    public Result<PageResult<MfaAdminRecordVO>> page(MfaAdminPageQuery query) {
        return Result.success(mfaAdminService.pageAdminRecords(query));
    }

    /**
     * 在当前工作租户下紧急重置指定用户的 MFA 凭据、恢复码与防重放状态并强退其全部在线会话。
     *
     * @param userId 目标用户主键
     * @return 空成功响应
     */
    @OperateLog(module = "多因素认证", type = OperateTypeEnum.UPDATE, description = "管理台重置目标用户 MFA 并强退在线会话")
    @SaCheckPermission("ext:auth-mfa:reset")
    @PostMapping("/{userId}/reset")
    public Result<Void> reset(@PathVariable("userId") Long userId) {
        mfaAdminService.resetUserMfa(userId);
        return Result.success();
    }
}
