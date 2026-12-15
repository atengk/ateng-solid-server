package io.github.atengk.solid.ext.sso.server.storage.request;

import lombok.Data;

/**
 * 机密客户端密钥轮换请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class SsoClientRotateSecretRequest {

    /**
     * 旧主密钥迁入副密钥后的宽限小时数（仅允许 {@code 0/1/6/24/72}；为空使用配置默认值）
     */
    private Integer graceHours;
}
