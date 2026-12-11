package io.github.atengk.solid.ext.auth.mfa.api.result;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code ext-auth-mfa} 多因素认证扩展独占业务错误码枚举（独占 {@code 115000 ~ 115999} 号段）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Getter
@AllArgsConstructor
public enum ExtAuthMfaResultCode implements IResultCode {

    /**
     * 多因素认证扩展未启用或 Cloud 跨服务配置不一致
     */
    MFA_EXTENSION_DISABLED(115001, "多因素认证服务未启用"),

    /**
     * 登录 MFA 挑战令牌不存在、已过期、阶段不匹配、已被并发消费或试错耗尽自毁
     */
    MFA_CHALLENGE_INVALID(115002, "多因素认证挑战已失效或过期，请重新登录"),

    /**
     * 动态 TOTP 验证码格式非法或校验不通过
     */
    MFA_TOTP_CODE_INVALID(115003, "动态验证码错误或已过期"),

    /**
     * 同一 30 秒时间步动态码已被使用
     */
    MFA_TOTP_CODE_REPLAYED(115004, "当前周期验证码已使用，请等待下一个动态码"),

    /**
     * 一次性恢复码无效或已被核销
     */
    MFA_RECOVERY_CODE_INVALID(115005, "恢复码无效或已被使用"),

    /**
     * 用户已启用有效 MFA 凭据，禁止重复绑定
     */
    MFA_ALREADY_BOUND(115006, "当前账号已启用多因素认证，请勿重复绑定"),

    /**
     * 用户尚未启用 MFA 凭据
     */
    MFA_NOT_BOUND(115007, "当前账号尚未启用多因素认证"),

    /**
     * 个人中心绑定会话令牌无效或已过期
     */
    MFA_BIND_SESSION_INVALID(115008, "绑定会话已失效，请重新获取二维码"),

    /**
     * 当前安全策略要求强制开启 MFA，禁止自助解绑
     */
    MFA_SELF_UNBIND_FORBIDDEN(115009, "当前安全策略要求强制开启多因素认证，禁止自助解绑"),

    /**
     * 个人中心解绑或重生成恢复码的二次安全验证失败
     */
    MFA_SECONDARY_VERIFY_FAILED(115010, "二次安全验证未通过，请核对后重试"),

    /**
     * 管理员在管理台尝试重置本人 MFA
     */
    MFA_ADMIN_SELF_RESET_FORBIDDEN(115011, "不能在管理台重置本人多因素认证，请前往个人中心操作"),

    /**
     * 非平台超级管理员尝试重置超级管理员账号的 MFA
     */
    MFA_ADMIN_RESET_SUPER_ADMIN_FORBIDDEN(115012, "无权重置平台超级管理员的多因素认证"),

    /**
     * 目标用户不存在或不在当前工作租户作用域内
     */
    MFA_TARGET_USER_NOT_FOUND(115013, "目标用户不存在或不在当前租户作用域内"),

    /**
     * 个人中心高敏操作连续验证失败触发短时频控锁定
     */
    MFA_SENSITIVE_OP_LOCKED(115014, "安全校验失败次数过多，请稍后再试");

    /**
     * 业务错误码
     */
    private final Integer code;

    /**
     * 默认面向前端的提示文案
     */
    private final String msg;
}
