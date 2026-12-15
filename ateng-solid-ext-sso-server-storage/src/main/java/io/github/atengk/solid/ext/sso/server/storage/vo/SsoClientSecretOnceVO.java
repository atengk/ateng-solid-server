package io.github.atengk.solid.ext.sso.server.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 机密客户端创建或密钥轮换一次性响应视图对象（仅本次响应携带 {@code plainSecret}，严禁落日志）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "plainSecret")
public class SsoClientSecretOnceVO {

    private SsoClientVO client;

    /**
     * 仅在 {@code CONFIDENTIAL} 客户端创建或轮换时一次性返回的原始明文密钥
     */
    private String plainSecret;
}
