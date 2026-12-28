package io.github.atengk.solid.ext.member.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * C 端会员本人已绑定正式外部渠道脱敏视图（严禁包含 {@code openId}、{@code unionId}、{@code revokeToken} 与 {@code appId}）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberBoundIdentityVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 正式外部渠道类型（{@code WECHAT_MP} / {@code WECHAT_APP} / {@code APPLE}）
     */
    private String channelType;

    /**
     * 该渠道首次绑定时间（同渠道多端记录取最早绑定时刻）
     */
    private LocalDateTime boundTime;

    /**
     * 最近经该渠道登录时间（同渠道多端记录取最新登录时刻）
     */
    private LocalDateTime lastLoginTime;

    /**
     * 服务端计算的当前是否允许解绑（解绑后剩余正式登录凭证数 {@code >= 1} 时为 {@code true}）
     */
    private boolean unbindable;
}
