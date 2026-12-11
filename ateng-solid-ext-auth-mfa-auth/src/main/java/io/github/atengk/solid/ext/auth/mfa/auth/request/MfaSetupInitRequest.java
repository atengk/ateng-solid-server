package io.github.atengk.solid.ext.auth.mfa.auth.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 强制首绑 MFA 初始化请求参数。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@ToString(exclude = "challengeToken")
public class MfaSetupInitRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 一阶段登录触发强制首绑时下发的挑战令牌（严禁日志输出）
     */
    @NotBlank(message = "挑战令牌不能为空")
    @Size(max = 256, message = "挑战令牌长度不合法")
    private String challengeToken;
}
