package io.github.atengk.solid.ext.sso.server.auth.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * SPA {@code /sso/consent} 授权探测/推进响应视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoAuthorizeInspectVO {

    /**
     * 推进状态：{@code REDIRECT} / {@code CONSENT_REQUIRED} / {@code REAUTH_REQUIRED}
     */
    private String status;

    /**
     * 后续确认或重登保留的授权请求句柄（{@code req1} 或绑定后的 {@code req2}）
     */
    private String authReqId;

    /**
     * {@code REDIRECT} 态直接回跳目标地址
     */
    private String redirectTo;

    /**
     * 客户端业务标识
     */
    private String clientId;

    /**
     * 客户端展示名称
     */
    private String clientName;

    /**
     * 客户端可选图标地址
     */
    private String logoUrl;

    /**
     * 客户端简介
     */
    private String description;

    /**
     * 本次授权请求的 Scope 列表
     */
    @Builder.Default
    private List<String> requestedScopes = Collections.emptyList();

    /**
     * 支持记忆持久化同意的 Scope 列表
     */
    @Builder.Default
    private List<String> rememberableScopes = Collections.emptyList();

    /**
     * 当前登录用户归属租户编码
     */
    private String tenantCode;

    /**
     * 当前登录用户名
     */
    private String username;
}
