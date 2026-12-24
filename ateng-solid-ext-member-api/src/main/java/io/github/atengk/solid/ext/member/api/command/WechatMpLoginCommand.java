package io.github.atengk.solid.ext.member.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 微信小程序登录/自动建档跨切片远程命令对象（敏感换码凭证排除出 {@code toString()}）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WechatMpLoginCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 终端小程序 AppID（来源于 {@code X-Mp-App-Id} 或请求体 {@code appId}）
     */
    private String mpAppId;

    /**
     * 请求携带的目标租户ID（来源于 {@code X-Tenant-Id}，可空）
     */
    private String requestedTenantId;

    /**
     * 微信 {@code wx.login()} 临时登录凭证
     */
    @ToString.Exclude
    private String jsCode;

    /**
     * 可选微信手机号快速验证临时凭证
     */
    @ToString.Exclude
    private String phoneCode;

    /**
     * 发起请求的客户端来源 IP（可空）
     */
    private String clientIp;
}
