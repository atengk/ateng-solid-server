package io.github.atengk.solid.ext.member.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * C 端会员外部渠道身份绑定传输对象（不含临时 {@code session_key} 等瞬时密钥）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberIdentityDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 身份绑定记录主键ID
     */
    private Long id;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 关联会员主键ID
     */
    private Long memberId;

    /**
     * 渠道类型（如 WECHAT_MP / WECHAT_APP / APPLE / ALIPAY_MP）
     */
    private String channelType;

    /**
     * 外部客户端应用 AppID
     */
    private String appId;

    /**
     * 渠道应用下唯一 OpenID
     */
    private String openId;

    /**
     * 跨应用联合 UnionID
     */
    private String unionId;

    /**
     * 首次绑定时间
     */
    private LocalDateTime boundTime;

    /**
     * 最近经该身份登录时间
     */
    private LocalDateTime lastLoginTime;
}
