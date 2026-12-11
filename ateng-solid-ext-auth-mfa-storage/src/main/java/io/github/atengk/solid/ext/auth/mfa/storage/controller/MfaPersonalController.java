package io.github.atengk.solid.ext.auth.mfa.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaBindConfirmRequest;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaSelfVerifyRequest;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaPersonalService;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaBindInitVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaRecoveryCodesVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.PersonalMfaStatusVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人中心 MFA 多因素认证自助管理控制器（路由前缀：{@code /admin/ext/auth-mfa/personal}）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Validated
@RestController
@RequestMapping("/admin/ext/auth-mfa/personal")
@RequiredArgsConstructor
@SaCheckLogin
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-mfa", name = "enabled", havingValue = "true")
public class MfaPersonalController {

    private final MfaPersonalService mfaPersonalService;

    /**
     * 查询当前登录账号在归属租户下的 MFA 启用状态与合规策略摘要。
     *
     * @return 个人 MFA 状态视图对象
     */
    @GetMapping("/status")
    public Result<PersonalMfaStatusVO> status() {
        return Result.success(mfaPersonalService.getPersonalStatus());
    }

    /**
     * 初始化当前账号 TOTP 绑定二维码与临时绑定会话令牌。
     *
     * @return 初始化绑定二维码载荷视图对象
     */
    @PostMapping("/bind/init")
    public Result<MfaBindInitVO> initBind() {
        return Result.success(mfaPersonalService.initPersonalBind());
    }

    /**
     * 核验绑定会话与动态口令后正式启用 MFA 并签发一次性明文恢复码。
     *
     * @param request 确认绑定请求参数
     * @return 一次性签发恢复码视图对象
     */
    @OperateLog(module = "多因素认证", type = OperateTypeEnum.INSERT, description = "个人中心绑定并启用 MFA")
    @PostMapping("/bind/confirm")
    public Result<MfaRecoveryCodesVO> confirmBind(@Valid @RequestBody MfaBindConfirmRequest request) {
        return Result.success(mfaPersonalService.confirmPersonalBind(request));
    }

    /**
     * 经 TOTP 或密码二次核验后自助解绑当前账号 MFA。
     *
     * @param request 二选一安全核验请求参数
     * @return 空成功响应
     */
    @OperateLog(module = "多因素认证", type = OperateTypeEnum.DELETE, description = "个人中心自助解绑 MFA")
    @PostMapping("/unbind")
    public Result<Void> unbind(@Valid @RequestBody MfaSelfVerifyRequest request) {
        mfaPersonalService.unbindPersonalMfa(request);
        return Result.success();
    }

    /**
     * 经 TOTP 或密码二次核验后作废旧恢复码并重新生成一批一次性明文恢复码。
     *
     * @param request 二选一安全核验请求参数
     * @return 新签发恢复码视图对象
     */
    @OperateLog(module = "多因素认证", type = OperateTypeEnum.UPDATE, description = "个人中心重新生成 MFA 恢复码")
    @PostMapping("/recovery-codes/regenerate")
    public Result<MfaRecoveryCodesVO> regenerateRecoveryCodes(@Valid @RequestBody MfaSelfVerifyRequest request) {
        return Result.success(mfaPersonalService.regenerateRecoveryCodes(request));
    }
}
