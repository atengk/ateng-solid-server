package io.github.atengk.solid.ext.open.platform.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 创建或轮换开放应用密钥后唯一一次返回明文 {@code appSecret} 的响应视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAppSecretCreatedVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 应用主键
     */
    private Long id;

    /**
     * 应用名称
     */
    private String appName;

    /**
     * 应用公钥标识
     */
    private String appKey;

    /**
     * 一次性明文主签名密钥（服务端永久不再回显）
     */
    private String appSecret;

    /**
     * 若保留旧主密钥下沉为副密钥时的宽限过期时间
     */
    private LocalDateTime secondarySecretExpireTime;

    /**
     * 创建或轮换生效时间
     */
    private LocalDateTime createTime;
}
