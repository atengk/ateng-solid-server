package io.github.atengk.solid.ext.member.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 微信 App（开放平台移动应用）原生登录/归并建档跨切片远程命令对象（授权凭证 {@code code} 排除出 {@code toString()}）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WechatAppLoginCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 通用多端客户端 AppID（来源于请求头 {@code X-Client-App-Id}，可空）
     */
    private String clientAppId;

    /**
     * 通用多端客户端渠道类型（来源于请求头 {@code X-Client-Channel}，缺省按 {@code MOBILE_APP}）
     */
    private String clientChannel;

    /**
     * 请求携带的目标租户ID（来源于 {@code X-Tenant-Id}，可空）
     */
    private String requestedTenantId;

    /**
     * 可选微信开放平台移动应用 AppID（未传时按路由上下文自动选取启用凭据）
     */
    private String appId;

    /**
     * 微信 SDK 返回的一次性临时授权码
     */
    @ToString.Exclude
    private String code;

    /**
     * 推导后的客户端设备类型（如 {@code APP-ANDROID} / {@code APP-IOS} / {@code MOBILE-APP}）
     */
    private String deviceType;

    /**
     * 发起请求的客户端来源 IP（可空）
     */
    private String clientIp;
}
