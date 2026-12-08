package io.github.atengk.solid.ext.auth.social.auth.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 社交授权链接申请请求体（覆盖未登录扫码登录 {@code mode=login} 与个人中心主动绑定 {@code mode=bind}）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
public class SocialAuthorizeRequest {

    /**
     * 社交渠道配置键（小写，如 github、wecom-main、oidc-keycloak）
     */
    @NotBlank(message = "社交渠道标识不能为空")
    @Size(max = 64, message = "社交渠道标识长度不能超过 64 位")
    private String providerKey;

    /**
     * 授权意图模式（{@code login} 或 {@code bind}，默认 {@code login}）
     */
    @Size(max = 16, message = "授权模式长度不能超过 16 位")
    private String mode = "login";

    /**
     * 可选目标租户业务编码（仅 {@code mode=login} 生效；{@code mode=bind} 时后端强制锁定当前登录主体归属租户）
     */
    @Size(max = 32, message = "租户编码长度不能超过 32 位")
    private String tenantCode;

    /**
     * 可选动态回调地址（必须命中允许 Origin 白名单且路径严格为 {@code /auth/social/callback}）
     */
    @Size(max = 512, message = "回调地址长度不能超过 512 位")
    private String redirectUri;

    /**
     * 可选登录/绑定完成后的站内安全回跳路径（仅限单个斜杠开头站内路径）
     */
    @Size(max = 512, message = "回跳地址长度不能超过 512 位")
    private String postLoginRedirect;
}
