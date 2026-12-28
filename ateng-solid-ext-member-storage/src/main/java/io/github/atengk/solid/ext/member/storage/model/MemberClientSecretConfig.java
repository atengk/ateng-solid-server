package io.github.atengk.solid.ext.member.storage.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 终端应用加密密钥配置 JSON 载荷（严禁输出至日志、响应体或前端表单回显）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberClientSecretConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 微信小程序或微信 App 渠道 AppSecret
     */
    @ToString.Exclude
    private String appSecret;

    /**
     * Sign in with Apple 注销吊销专用 .p8 私钥 PEM 原文（加密落库，永不明文回显）
     */
    @ToString.Exclude
    private String applePrivateKeyPem;

    /**
     * 仅含 {@code appSecret} 的兼容构造器。
     *
     * @param appSecret 渠道密钥
     */
    public MemberClientSecretConfig(String appSecret) {
        this.appSecret = appSecret;
    }
}
