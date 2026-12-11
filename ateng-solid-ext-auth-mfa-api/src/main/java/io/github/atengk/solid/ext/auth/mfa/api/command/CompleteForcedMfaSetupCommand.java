package io.github.atengk.solid.ext.auth.mfa.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 强制首绑 MFA 激活确认与落库指令。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"totpSecret", "code"})
public class CompleteForcedMfaSetupCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 显式定界的租户主键
     */
    private Long tenantId;

    /**
     * 目标用户主键
     */
    private Long userId;

    /**
     * 暂存未激活的 Base32 TOTP 密钥明文（仅随首绑确认指令传递至存储切片加密落库，严禁日志打印）
     */
    private String totpSecret;

    /**
     * 固化 TOTP HMAC 摘要算法（默认 {@code SHA1}）
     */
    private String totpAlgorithm;

    /**
     * 固化动态口令位数（默认 {@code 6}）
     */
    private int totpDigits;

    /**
     * 固化时间步长周期秒数（默认 {@code 30}）
     */
    private int totpPeriod;

    /**
     * 用户扫码后回填的确认动态验证码（严禁日志打印）
     */
    private String code;
}
