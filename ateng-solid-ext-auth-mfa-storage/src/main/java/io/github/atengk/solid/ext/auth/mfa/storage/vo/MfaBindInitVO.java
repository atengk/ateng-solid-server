package io.github.atengk.solid.ext.auth.mfa.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 个人中心初始化 TOTP 绑定二维码载荷视图对象。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"bindToken", "secret", "otpauthUri"})
public class MfaBindInitVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 一次性绑定确认会话令牌
     */
    private String bindToken;

    /**
     * 无填充大写 Base32 密钥（用于前端手工录入副本展示）
     */
    private String secret;

    /**
     * 标准 {@code otpauth://totp/} 二维码URI
     */
    private String otpauthUri;

    /**
     * 签发方名称
     */
    private String issuer;

    /**
     * 账户标识（单租户为用户名；多租户为 {@code username@tenantCode}）
     */
    private String account;

    /**
     * 动态验证码位数
     */
    private int digits;

    /**
     * 时间步长周期（秒）
     */
    private int period;

    /**
     * 绑定会话剩余有效秒数
     */
    private long expireSeconds;
}
