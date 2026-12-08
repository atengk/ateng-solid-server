package io.github.atengk.solid.ext.auth.social.auth.store;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 社交直登一次性票据（{@code socialLoginTicket}）持久化载荷（默认有效期 60 秒）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SocialLoginTicketPayload implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 票据签发时锁定的目标租户主键
     */
    private Long tenantId;

    /**
     * 票据签发时锁定的目标租户业务编码
     */
    private String tenantCode;

    /**
     * 已匹配绑定的本地后台用户主键
     */
    private Long userId;

    /**
     * 社交渠道配置键（小写）
     */
    private String providerKey;

    /**
     * 社交平台协议类型
     */
    private String providerType;

    /**
     * 归一化外部作用域
     */
    private String externalScope;

    /**
     * 归一化不可变外部用户主标识
     */
    private String externalUserId;

    /**
     * 外部登录名展示快照
     */
    private String externalUsername;

    /**
     * 外部昵称展示快照
     */
    private String externalNickname;

    /**
     * 外部头像安全链接快照
     */
    private String externalAvatar;
}
