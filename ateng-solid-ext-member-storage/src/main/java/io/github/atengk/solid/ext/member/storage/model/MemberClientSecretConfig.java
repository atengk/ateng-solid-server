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
     * 微信小程序或其他终端渠道 AppSecret
     */
    @ToString.Exclude
    private String appSecret;
}
