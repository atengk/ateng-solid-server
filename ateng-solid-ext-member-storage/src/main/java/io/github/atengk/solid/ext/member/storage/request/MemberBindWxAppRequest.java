package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * C 端已登录会员绑定微信 App（开放平台移动应用）请求载荷。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
public class MemberBindWxAppRequest {

    /**
     * 微信移动应用 SDK 返回的一次性授权码
     */
    @NotBlank(message = "微信授权码不能为空")
    @ToString.Exclude
    private String code;

    /**
     * 可选指定微信 App 客户端 AppID（留空自动按当前路由上下文解析默认启用客户端）
     */
    private String appId;
}
