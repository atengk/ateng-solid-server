package io.github.atengk.solid.ext.auth.social.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 第三方社交账号绑定跨切片传输摘要对象（严格剥离 OAuth 令牌、原始属性与联系隐私字段）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SocialBindingDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 绑定记录主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联后台用户主键
     */
    private Long userId;

    /**
     * 社交渠道配置键（小写，如 github、wecom-main）
     */
    private String providerKey;

    /**
     * 社交平台协议类型（如 WECOM、DINGTALK、FEISHU、WECHAT_OPEN、GITHUB、GITEE、OIDC）
     */
    private String providerType;

    /**
     * 归一化外部作用域（无作用域平台固定为空串）
     */
    private String externalScope;

    /**
     * 归一化不可变外部用户主标识
     */
    private String externalUserId;

    /**
     * 原始跨应用联合标识（可选）
     */
    private String externalUnionId;

    /**
     * 原始应用级开放标识（可选）
     */
    private String externalOpenId;

    /**
     * 外部登录名展示快照
     */
    private String externalUsername;

    /**
     * 外部昵称展示快照
     */
    private String externalNickname;

    /**
     * 外部头像安全链接快照（仅限 http/https）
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
