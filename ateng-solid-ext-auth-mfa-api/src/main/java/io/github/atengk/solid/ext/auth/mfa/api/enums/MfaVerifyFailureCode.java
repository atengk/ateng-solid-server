package io.github.atengk.solid.ext.auth.mfa.api.enums;

import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 二阶段 MFA 凭据校验结构化失败原因编码枚举（用于跨进程无异常处理后的统一挑战计数与防爆破锁定）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Getter
@AllArgsConstructor
public enum MfaVerifyFailureCode implements IBaseEnum<String> {

    /**
     * 核验通过（无失败原因）
     */
    NONE("NONE", "校验通过"),

    /**
     * 目标用户尚未绑定有效 MFA 凭据
     */
    NOT_ENROLLED("NOT_ENROLLED", "用户尚未启用多因素认证"),

    /**
     * 提交的 TOTP 动态口令格式非法
     */
    TOTP_FORMAT_INVALID("TOTP_FORMAT_INVALID", "动态验证码格式非法"),

    /**
     * 提交的 TOTP 动态口令校验不匹配或已过期
     */
    TOTP_INVALID("TOTP_INVALID", "动态验证码不匹配或已过期"),

    /**
     * 提交的 TOTP 动态口令已在同时间步内使用，触发防重放拦截
     */
    TOTP_REPLAYED("TOTP_REPLAYED", "同时间步验证码已被重放"),

    /**
     * 分布式防重放存储不可用，按 Fail-Closed 策略拒绝放行
     */
    REPLAY_GUARD_UNAVAILABLE("REPLAY_GUARD_UNAVAILABLE", "防重放存储不可用"),

    /**
     * 提交的一次性恢复码无效、格式非法或已被核销
     */
    RECOVERY_CODE_INVALID("RECOVERY_CODE_INVALID", "恢复码无效或已被使用");

    /**
     * 失败编码
     */
    private final String code;

    /**
     * 失败原因说明
     */
    private final String label;
}
