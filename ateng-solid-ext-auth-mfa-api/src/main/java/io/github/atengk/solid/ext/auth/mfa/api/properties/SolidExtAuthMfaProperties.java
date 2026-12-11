package io.github.atengk.solid.ext.auth.mfa.api.properties;

import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaEnforcePolicy;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code ext-auth-mfa} TOTP 多因素认证与恢复码扩展强类型配置属性（前缀：{@code ateng.solid.ext.auth-mfa}）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.auth-mfa")
public class SolidExtAuthMfaProperties {

    /**
     * 是否启用 {@code ext-auth-mfa} 多因素认证扩展（默认关闭）
     */
    private boolean enabled = false;

    /**
     * 全局 MFA 强制策略（默认 {@link MfaEnforcePolicy#OPTIONAL} 用户自愿开启）
     */
    private MfaEnforcePolicy enforcePolicy = MfaEnforcePolicy.OPTIONAL;

    /**
     * 豁免二阶段 MFA 挑战的一阶段主授权模式编码列表（大小写不敏感匹配）
     */
    private List<String> exemptGrantTypes = new ArrayList<>();

    /**
     * TOTP {@code otpauth://} 签发方显示名称（严禁包含冒号 {@code :} 或 ASCII 控制字符）
     */
    private String issuer = "Ateng Solid";

    /**
     * 登录期 {@code VERIFY} 挑战令牌有效期（秒，范围 {@code 60 ~ 900}，默认 300 秒）
     */
    private int challengeExpireSeconds = 300;

    /**
     * 强制首绑 {@code SETUP} 挑战与个人中心绑定令牌有效期（秒，范围 {@code 120 ~ 1800}，默认 600 秒）
     */
    private int setupChallengeExpireSeconds = 600;

    /**
     * 单挑战/绑定令牌最大允许失败次数（范围 {@code 3 ~ 10}，默认 5 次）
     */
    private int challengeMaxAttempts = 5;

    /**
     * 非生产环境无 Redis 时单机内存挑战与绑定令牌缓存容量上限（默认 10000）
     */
    private int inMemoryMaxEntries = 10_000;

    /**
     * 个人中心解绑或重生成恢复码在滑窗周期内最大允许核验失败次数（默认 5 次）
     */
    private int sensitiveOpMaxAttempts = 5;

    /**
     * 个人中心高敏操作试错锁定周期（秒，默认 900 秒即 15 分钟）
     */
    private int sensitiveOpLockSeconds = 900;

    /**
     * 校验并返回规范化后的 TOTP 签发方名称（非空白、不含冒号与 ASCII 控制字符）。
     *
     * @return 去首尾空格的合法签发方名称
     * @throws IllegalStateException 当签发方为空或包含非法字符时抛出
     */
    public String requireValidIssuer() {
        if (!StringUtils.hasText(issuer)) {
            throw new IllegalStateException("ateng.solid.ext.auth-mfa.issuer 不能为空白");
        }
        String trimmed = issuer.trim();
        if (trimmed.indexOf(':') >= 0 || containsAsciiControlChar(trimmed)) {
            throw new IllegalStateException("ateng.solid.ext.auth-mfa.issuer 不允许包含冒号 ':' 或 ASCII 控制字符");
        }
        return trimmed;
    }

    private static boolean containsAsciiControlChar(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch <= 0x1F || ch == 0x7F) {
                return true;
            }
        }
        return false;
    }
}
