package io.github.atengk.solid.ext.sso.server.auth.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * SPA {@code /sso/consent} 授权确认/拒绝响应视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoAuthorizeConfirmVO {

    /**
     * 固定返回 {@code REDIRECT}
     */
    private String status;

    /**
     * 携带 {@code code}/{@code state} 或 {@code error=access_denied} 的客户端回调地址
     */
    private String redirectTo;
}
