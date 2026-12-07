package io.github.atengk.solid.ext.auth.otp.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 双通道验证码登录扩展（{@code ext-auth-otp}）独占业务错误码枚举（号段：112001 ~ 112009）。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Getter
@AllArgsConstructor
public enum ExtAuthOtpResultCode implements IResultCode {

    /**
     * 扩展总开关或所请求的短信/邮箱子通道未启用
     */
    OTP_CHANNEL_DISABLED(112001, "当前验证码登录通道未启用"),

    /**
     * 手机号码或电子邮箱格式不符合通道规范
     */
    OTP_TARGET_INVALID(112002, "手机号或邮箱格式不正确"),

    /**
     * 验证码为空、格式错误、已过期、不匹配或期间绑定账号失效
     */
    OTP_CODE_INVALID(112003, "验证码错误或已过期，请核对后重试"),

    /**
     * 单条验证码连续试错达到上限已被冻结，须重新发送获取新码
     */
    OTP_CODE_FROZEN(112004, "当前验证码错误次数过多已失效，请重新获取"),

    /**
     * 处于重发冷却窗口期内（需配合异常定制器返回剩余秒数）
     */
    OTP_SEND_COOLDOWN(112005, "验证码发送过于频繁，请稍后再试"),

    /**
     * 命中归一化目标或客户端来源 IP 的小时/天发码配额上限
     */
    OTP_RATE_LIMIT_EXCEEDED(112006, "验证码请求次数已达上限，请稍后再试"),

    /**
     * 底层短信/邮件发送失败或发信通道未完成有效装配
     */
    OTP_DELIVERY_FAILED(112007, "验证码发送失败，请稍后重试或联系管理员"),

    /**
     * 仅关闭防枚举开关时，当前租户下不存在匹配目标的后台账号
     */
    OTP_ACCOUNT_NOT_FOUND(112008, "该手机号或邮箱未绑定可用后台账号"),

    /**
     * 启用 Redis 分布式存储时底层访问异常，严格 Fail-Closed 拒绝回退
     */
    OTP_STORE_UNAVAILABLE(112009, "验证码服务暂时不可用，请稍后重试");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认业务错误提示文案
     */
    private final String msg;
}
