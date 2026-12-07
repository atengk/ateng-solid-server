package io.github.atengk.solid.ext.auth.otp.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Locale;

/**
 * 一次性验证码认证通道枚举（短信与邮箱双通道），统一约束通道编码、防爆破隔离主体键与成功审计描述文案。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Getter
@AllArgsConstructor
public enum OtpChannel {

    /**
     * 手机短信验证码通道
     */
    SMS("sms", "短信验证码", "短信验证码登录成功"),

    /**
     * 电子邮箱验证码通道
     */
    EMAIL("email", "邮箱验证码", "邮箱验证码登录成功");

    /**
     * 协议层通道与授权模式标识
     */
    private final String code;

    /**
     * 通道中文展示名称
     */
    private final String displayName;

    /**
     * 登录成功审计日志默认描述文案
     */
    private final String loginSuccessMessage;

    /**
     * 忽略大小写与首尾空白将外部通道入参解析为 {@link OtpChannel}；未知通道返回 {@code null}。
     *
     * @param rawChannel 外部传入通道标识
     * @return 匹配的通道枚举，未知或空白时返回 {@code null}
     */
    public static OtpChannel fromCode(String rawChannel) {
        if (rawChannel == null || rawChannel.isBlank()) {
            return null;
        }
        String normalized = rawChannel.trim().toLowerCase(Locale.ROOT);
        for (OtpChannel channel : values()) {
            if (channel.code.equals(normalized)) {
                return channel;
            }
        }
        return null;
    }

    /**
     * 构造按通道隔离的防爆破主体锁定键（与账密用户名主键物理隔离）。
     *
     * @param normalizedTarget 已校验且归一化后的手机号或小写邮箱
     * @return 通道隔离防爆破主体键，如 {@code otp:sms:13800138000}
     */
    public String buildLockAccountKey(String normalizedTarget) {
        return "otp:" + code + ":" + normalizedTarget;
    }

    /**
     * 构造登录失败审计日志写入的脱敏展示主体（避免留空或泄漏联系明文）。
     *
     * @param maskedTarget 已脱敏的目标手机号或邮箱
     * @return 脱敏审计展示主体，如 {@code otp:sms:138****8000}
     */
    public String buildAuditUsername(String maskedTarget) {
        return "otp:" + code + ":" + maskedTarget;
    }
}
