package io.github.atengk.solid.ext.member.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端启动引导配置响应传输对象（零密钥公开视图）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberBootConfigDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 是否开启多租户模式
     */
    private boolean tenantEnabled;

    /**
     * 经路由真值表裁决后的最终有效租户ID
     */
    private Long effectiveTenantId;

    /**
     * 最终有效租户显示名称
     */
    private String tenantName;

    /**
     * 命中终端应用模式（{@code STANDALONE} / {@code PLATFORM_AGGREGATED} / 空）
     */
    private String clientMode;

    /**
     * 当前场景是否可用微信小程序登录
     */
    private boolean wechatMpEnabled;

    /**
     * 当前场景是否可用微信 App 登录
     */
    private boolean wechatAppEnabled;

    /**
     * 当前场景是否可用 Sign in with Apple 登录
     */
    private boolean appleLoginEnabled;

    /**
     * 当前场景是否可用短信验证码登录
     */
    private boolean smsLoginEnabled;

    /**
     * 目标租户是否已启用并获授商城扩展能力
     */
    private boolean mallEnabled;

    /**
     * 当前环境是否开放演示模拟登录
     */
    private boolean mockLoginEnabled;

    /**
     * 是否开放匿名门店列表查询接口
     */
    private boolean publicTenantListEnabled;
}
