package io.github.atengk.solid.ext.auth.social.auth.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 首登待绑定界面非敏外部社交账号展示预览视图。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SocialPreviewVO {

    /**
     * 社交渠道配置键（小写）
     */
    private String providerKey;

    /**
     * 社交平台协议类型
     */
    private String providerType;

    /**
     * 外部昵称展示快照
     */
    private String nickname;

    /**
     * 外部安全头像链接快照
     */
    private String avatar;

    /**
     * 外部登录名展示快照
     */
    private String username;
}
