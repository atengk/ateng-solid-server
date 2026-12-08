package io.github.atengk.solid.ext.auth.social.api.result;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 社交登录与账号绑定扩展业务错误码枚举（专属分段：113000 ~ 113999）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
public enum ExtAuthSocialResultCode implements IResultCode {

    /**
     * 社交登录扩展未开启，或 Cloud 跨服务配置漂移导致存储服务未就绪
     */
    SOCIAL_EXTENSION_DISABLED(113001, "社交登录扩展未启用"),

    /**
     * 请求的社交渠道未配置、未启用或底层适配器缺失
     */
    SOCIAL_PROVIDER_UNAVAILABLE(113002, "当前社交登录渠道不可用"),

    /**
     * 动态授权回调地址或站内回跳地址不合法，或未命中配置白名单
     */
    SOCIAL_REDIRECT_URI_INVALID(113003, "授权回调或回跳地址不合法"),

    /**
     * OAuth2/OIDC 防伪 state 缺失、已过期、已消费或与当前渠道不匹配
     */
    SOCIAL_STATE_INVALID(113004, "授权状态已过期或无效，请重新发起授权"),

    /**
     * 社交直登或首次绑定一次性票据失效、跨租户不匹配或禁止链式绑定
     */
    SOCIAL_TICKET_INVALID(113005, "社交登录或绑定凭证已失效，请重新授权"),

    /**
     * 目标第三方身份在当前租户下已被其他后台账号绑定
     */
    SOCIAL_ACCOUNT_ALREADY_BOUND(113006, "该第三方账号已被其他后台账号绑定"),

    /**
     * 当前后台账号在同租户下指定渠道已绑定其他第三方账号
     */
    SOCIAL_CHANNEL_ALREADY_BOUND(113007, "当前账号已绑定该渠道的其他第三方账号，请先解绑"),

    /**
     * 个人中心执行解绑时未找到匹配的活跃绑定记录
     */
    SOCIAL_BINDING_NOT_FOUND(113008, "未找到对应的社交账号绑定记录"),

    /**
     * 登录态绑定回调主体或归属租户与发起授权时不一致
     */
    SOCIAL_BIND_PRINCIPAL_MISMATCH(113009, "绑定会话主体与授权发起人不匹配，请重新发起绑定"),

    /**
     * 社交认证票据或状态 Redis 存储访问异常（严格 Fail-Closed）
     */
    SOCIAL_STORE_UNAVAILABLE(113010, "社交认证状态服务暂时不可用，请稍后重试"),

    /**
     * 上游第三方平台换码、令牌校验或 OIDC 验签失败
     */
    SOCIAL_EXCHANGE_FAILED(113011, "第三方平台授权校验失败，请稍后重试"),

    /**
     * 第三方返回快照虚拟账号，依据后台风控策略拒绝登录或绑定
     */
    SOCIAL_SNAPSHOT_USER_REJECTED(113012, "当前为第三方快照虚拟账号，请完成完整授权后再试");

    /**
     * 业务错误码
     */
    private final Integer code;

    /**
     * 默认错误提示文案
     */
    private final String msg;
}
