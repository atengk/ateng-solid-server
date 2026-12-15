package io.github.atengk.solid.ext.sso.server.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 零私钥 JWKS 公钥运行时 DTO，仅携带公钥参数与生命周期状态，严禁暴露私钥 PEM。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoJwkPublicDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String kid;
    private String alg;
    private Integer keySize;
    private String status;
    private String publicKeyPem;
    private String modulusBase64Url;
    private String exponentBase64Url;
    private LocalDateTime activatedTime;
    private LocalDateTime retiredTime;
    private LocalDateTime expireTime;
}
