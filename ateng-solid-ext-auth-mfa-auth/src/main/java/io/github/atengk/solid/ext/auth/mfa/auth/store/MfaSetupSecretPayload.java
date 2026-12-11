package io.github.atengk.solid.ext.auth.mfa.auth.store;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 强制首绑阶段按挑战令牌关联暂存的未激活 TOTP 开户密钥载体（确认前绝不落库）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"totpSecret", "otpauthUri"})
public class MfaSetupSecretPayload implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 无填充大写 Base32 密钥（确认激活后透传至存储切片加密落库，严禁日志输出）
     */
    private String totpSecret;

    /**
     * 标准 {@code otpauth://totp/} 扫码绑定 URI（严禁日志输出）
     */
    private String otpauthUri;

    /**
     * 签发方名称
     */
    private String issuer;

    /**
     * 认证器展示账户标签
     */
    private String account;

    /**
     * 固化 TOTP HMAC 摘要算法编码
     */
    private String totpAlgorithm;

    /**
     * 固化动态口令位数
     */
    private int totpDigits;

    /**
     * 固化时间步长周期秒数
     */
    private int totpPeriod;
}
