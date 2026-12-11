package io.github.atengk.solid.ext.auth.mfa.storage.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 个人中心敏感操作（解绑 MFA 或重新生成恢复码）二选一安全核验请求参数。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@ToString(exclude = "verifyCode")
public class MfaSelfVerifyRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 二次核验方式（仅允许 {@code totp} 或 {@code password}）
     */
    @NotBlank(message = "核验方式不能为空")
    @Size(max = 32, message = "核验方式长度不合法")
    private String verifyMode;

    /**
     * 对应核验方式的动态口令或当前账号登录密码（严禁日志打印）
     */
    @NotBlank(message = "核验凭据不能为空")
    @Size(max = 128, message = "核验凭据长度不合法")
    private String verifyCode;
}
