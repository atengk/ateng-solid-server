package io.github.atengk.solid.ext.auth.social.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 个人中心当前已绑定第三方社交账号展示视图对象。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SocialBindingVO {

    /**
     * 社交渠道配置键（小写，如 github、wecom-main）
     */
    private String providerKey;

    /**
     * 社交平台协议类型（如 WECOM、DINGTALK、FEISHU、WECHAT_OPEN、GITHUB、GITEE、OIDC）
     */
    private String providerType;

    /**
     * 外部昵称展示快照
     */
    private String externalNickname;

    /**
     * 外部登录名展示快照
     */
    private String externalUsername;

    /**
     * 外部头像安全链接快照
     */
    private String externalAvatar;

    /**
     * 首次绑定时间
     */
    private LocalDateTime boundTime;

    /**
     * 最近一次社交登录时间
     */
    private LocalDateTime lastLoginTime;
}
