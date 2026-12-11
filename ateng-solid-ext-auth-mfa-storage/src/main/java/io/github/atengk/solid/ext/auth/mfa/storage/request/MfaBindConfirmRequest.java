package io.github.atengk.solid.ext.auth.mfa.storage.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 个人中心绑定 TOTP 确认激活请求参数。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@ToString(exclude = {"bindToken", "totpCode"})
public class MfaBindConfirmRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 初始化绑定时签发的一次性绑定会话令牌
     */
    @NotBlank(message = "绑定会话令牌不能为空")
    @Size(max = 256, message = "绑定会话令牌长度不合法")
    private String bindToken;

    /**
     * 用户扫码后从认证器获取的 6~8 位动态口令
     */
    @NotBlank(message = "动态验证码不能为空")
    @Size(max = 16, message = "动态验证码长度不合法")
    private String totpCode;
}
