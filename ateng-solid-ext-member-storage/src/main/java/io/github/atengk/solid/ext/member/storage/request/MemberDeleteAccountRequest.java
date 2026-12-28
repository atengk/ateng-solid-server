package io.github.atengk.solid.ext.member.storage.request;

import lombok.Data;
import lombok.ToString;

/**
 * C 端会员即时自助账号注销请求载荷。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
public class MemberDeleteAccountRequest {

    /**
     * 已绑定手机号会员必填的 {@code DELETE_ACCOUNT} 场景短信验证码；纯三方未绑手机会员留空
     */
    @ToString.Exclude
    private String smsCode;

    /**
     * 显式二次确认标识（必须为 {@code true}）
     */
    private Boolean confirmed;
}
