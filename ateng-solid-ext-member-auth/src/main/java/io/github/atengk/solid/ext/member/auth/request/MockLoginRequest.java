package io.github.atengk.solid.ext.member.auth.request;

import lombok.Data;
import lombok.ToString;

/**
 * 非生产环境 C 端模拟登录请求载荷（全部字段均可选）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MockLoginRequest {

    /**
     * 可选模拟手机号
     */
    @ToString.Exclude
    private String phone;

    /**
     * 可选模拟昵称
     */
    private String nickname;

    /**
     * 可选模拟渠道 OpenID
     */
    private String openId;

    /**
     * 可选终端小程序 AppID
     */
    private String appId;

    /**
     * 可选客户端设备类型（优先于 {@code X-App-Platform} 请求头与端点默认值 {@code MOCK}）
     */
    private String deviceType;
}
