package io.github.atengk.solid.ext.message.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息渠道敏感凭据配置状态只读脱敏视图（绝对不含任何明文凭据或完整 Webhook Token）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageChannelSecretStatusVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 是否已配置群机器人 Webhook 地址
     */
    private boolean webhookUrlConfigured;

    /**
     * 脱敏展示的 Webhook 地址（隐藏查询串及末段 Token）
     */
    private String webhookUrlMasked;

    /**
     * 是否已配置群机器人加签密钥
     */
    private boolean webhookSecretConfigured;

    /**
     * 是否已配置云短信 AccessKeySecret
     */
    private boolean accessKeySecretConfigured;

    /**
     * 是否已配置 SMTP 授权码或口令
     */
    private boolean passwordConfigured;

    /**
     * 是否已配置 SMTP XOAUTH2 访问令牌
     */
    private boolean accessTokenConfigured;
}
