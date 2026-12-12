package io.github.atengk.solid.ext.open.platform.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 创建或轮换出站 Webhook 签名密钥后唯一一次返回明文 {@code webhookSecret} 的响应视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenWebhookSecretCreatedVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Webhook 订阅端点主键
     */
    private Long id;

    /**
     * 订阅端点名称
     */
    private String webhookName;

    /**
     * 一次性明文主签名密钥（{@code whsec_} 前缀，服务端永久不再回显）
     */
    private String webhookSecret;

    /**
     * 若保留旧主密钥下沉为副密钥时的宽限过期时间
     */
    private LocalDateTime secondarySecretExpireTime;

    /**
     * 创建或轮换生效时间
     */
    private LocalDateTime createTime;
}
