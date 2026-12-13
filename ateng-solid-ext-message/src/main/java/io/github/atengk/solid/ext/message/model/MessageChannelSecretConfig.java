package io.github.atengk.solid.ext.message.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息渠道敏感凭据模型（仅限服务内解密及落库 {@code secret_config_json} 密文列，严禁输出至日志与管理端 VO）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class MessageChannelSecretConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 群机器人完整 Webhook 回调地址（含鉴权参数）
     */
    private String webhookUrl;

    /**
     * 群机器人加签密钥（如钉钉 SEC 密钥 / 飞书签名密钥）
     */
    private String webhookSecret;

    /**
     * 云短信访问密钥（AccessKeySecret）
     */
    private String accessKeySecret;

    /**
     * SMTP 登录口令或授权码
     */
    private String password;

    /**
     * SMTP XOAUTH2 访问令牌
     */
    private String accessToken;

    @Override
    public String toString() {
        return "MessageChannelSecretConfig["
                + "webhookUrlConfigured=" + (webhookUrl != null && !webhookUrl.isBlank())
                + ", webhookSecretConfigured=" + (webhookSecret != null && !webhookSecret.isBlank())
                + ", accessKeySecretConfigured=" + (accessKeySecret != null && !accessKeySecret.isBlank())
                + ", passwordConfigured=" + (password != null && !password.isBlank())
                + ", accessTokenConfigured=" + (accessToken != null && !accessToken.isBlank())
                + ']';
    }
}
