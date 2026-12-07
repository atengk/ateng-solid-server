package io.github.atengk.solid.ext.auth.otp.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.DesensitizeUtil;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 验证码通道目标格式校验、统一归一化及安全脱敏辅助工具（与用户管理侧联系正则保持同源一致）。
 *
 * @author Ateng
 * @since 2026-12-07
 */
public final class OtpTargetNormalizer {

    private static final int MAX_EMAIL_LENGTH = 64;
    private static final Pattern MOBILE_PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private OtpTargetNormalizer() {
    }

    /**
     * 按通道规范校验并归一化手机号或电子邮箱；格式非法或超长时抛出 {@code 112002}。
     *
     * @param channel   目标通道
     * @param rawTarget 原始输入目标（允许首尾空白）
     * @return 归一化后的目标字符串（邮箱固定转为 {@link Locale#ROOT} 小写）
     * @throws BusinessException 目标格式不合法时抛出 {@link ExtAuthOtpResultCode#OTP_TARGET_INVALID}
     */
    public static String normalizeAndValidate(OtpChannel channel, String rawTarget) {
        if (channel == null || !StringUtils.hasText(rawTarget)) {
            throw new BusinessException(ExtAuthOtpResultCode.OTP_TARGET_INVALID);
        }
        String trimmed = rawTarget.trim();
        return switch (channel) {
            case SMS -> {
                if (!MOBILE_PHONE_PATTERN.matcher(trimmed).matches()) {
                    throw new BusinessException(ExtAuthOtpResultCode.OTP_TARGET_INVALID, "请输入合法的 11 位手机号码");
                }
                yield trimmed;
            }
            case EMAIL -> {
                String lower = trimmed.toLowerCase(Locale.ROOT);
                if (lower.length() > MAX_EMAIL_LENGTH || !EMAIL_PATTERN.matcher(lower).matches()) {
                    throw new BusinessException(ExtAuthOtpResultCode.OTP_TARGET_INVALID, "电子邮箱格式不合法或长度超过 64 个字符");
                }
                yield lower;
            }
        };
    }

    /**
     * 对已校验或待展示的目标手机号/邮箱执行掩码脱敏，确保响应体、WARN 日志及审计记录不泄漏明文隐私。
     *
     * @param channel 目标通道
     * @param target  目标文本
     * @return 脱敏后的掩码文本；若原文本为空则返回 {@code "unknown"}
     */
    public static String maskTarget(OtpChannel channel, String target) {
        if (!StringUtils.hasText(target)) {
            return "unknown";
        }
        String trimmed = target.trim();
        if (channel == OtpChannel.SMS) {
            return DesensitizeUtil.mobilePhone(trimmed);
        }
        if (channel == OtpChannel.EMAIL) {
            int atIndex = trimmed.indexOf('@');
            if (atIndex >= 1) {
                return trimmed.charAt(0) + "***" + trimmed.substring(atIndex);
            }
            return "***";
        }
        return DesensitizeUtil.mask(trimmed, Math.min(1, trimmed.length()), Math.max(1, trimmed.length() - 1));
    }
}
