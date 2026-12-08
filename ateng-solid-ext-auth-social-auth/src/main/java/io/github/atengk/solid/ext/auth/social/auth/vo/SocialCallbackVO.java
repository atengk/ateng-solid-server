package io.github.atengk.solid.ext.auth.social.auth.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 第三方社交授权回调处理结果视图（统一分流 {@code LOGIN_READY / BIND_REQUIRED / BOUND / CANCELLED} 四态）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SocialCallbackVO {

    /**
     * 本次授权意图模式（{@code login} 或 {@code bind}）
     */
    private String mode;

    /**
     * 回调处理状态（{@code LOGIN_READY} | {@code BIND_REQUIRED} | {@code BOUND} | {@code CANCELLED}）
     */
    private String status;

    /**
     * 社交直登一次性票据（仅 {@code LOGIN_READY} 时返回）
     */
    private String loginTicket;

    /**
     * 社交首登绑定一次性票据（仅 {@code BIND_REQUIRED} 时返回）
     */
    private String bindTicket;

    /**
     * 票据有效期（秒，仅 {@code LOGIN_READY} 与 {@code BIND_REQUIRED} 时返回）
     */
    private Long expireSeconds;

    /**
     * 本次授权锁定的租户业务编码
     */
    private String tenantCode;

    /**
     * 站内安全回跳路径（可空）
     */
    private String postLoginRedirect;

    /**
     * 非敏外部账号预览信息（可空）
     */
    private SocialPreviewVO socialPreview;

    /**
     * 状态提示文案（如取消授权说明）
     */
    private String message;
}
