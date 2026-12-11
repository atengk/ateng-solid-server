package io.github.atengk.solid.ext.auth.mfa.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 二阶段 TOTP 动态验证码就地校验指令（定界到指定租户与用户）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "code")
public class VerifyTotpCommand implements Serializable {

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
     * 待校验的 6~8 位动态口令（严禁日志打印）
     */
    private String code;
}
