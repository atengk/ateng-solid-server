package io.github.atengk.solid.ext.member.auth.request;

import lombok.Data;
import lombok.ToString;

/**
 * C 端会员短信验证码发送请求载荷。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class SmsSendRequest {

    /**
     * 接收短信的手机号（{@code LOGIN} 与 {@code BIND_PHONE} 必填；{@code DELETE_ACCOUNT} 可留空自动取本人已绑手机号）
     */
    @ToString.Exclude
    private String phone;

    /**
     * 业务场景（{@code LOGIN} / {@code BIND_PHONE} / {@code DELETE_ACCOUNT}，默认 {@code LOGIN}）
     */
    private String scene;
}
