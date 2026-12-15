package io.github.atengk.solid.ext.sso.server.auth.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 两阶段授权同意确认或拒绝请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class SsoAuthorizeConfirmRequest {

    /**
     * 绑定当前登录主体的授权请求句柄（{@code req2}）
     */
    @NotBlank(message = "authReqId 不能为空")
    private String authReqId;

    /**
     * 是否批准授权（{@code true} 批准签发授权码，{@code false} 拒绝回跳 {@code access_denied}）
     */
    @NotNull(message = "approved 不能为空")
    private Boolean approved;

    /**
     * 用户实际勾选批准的 Scope 子集（批准时严禁超出原请求范围或剔除 {@code openid}）
     */
    private List<String> approvedScopes;
}
