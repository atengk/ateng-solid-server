package io.github.atengk.solid.ext.auth.social.auth.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 社交平台授权页链接响应视图。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SocialAuthorizeVO {

    /**
     * 拼接完整 state、PKCE 与回调地址后的第三方授权跳转链接
     */
    private String authorizeUrl;
}
