package io.github.atengk.solid.ext.sso.server.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * JWK 签名密钥列表项只读视图对象（零私钥字段）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoJwkKeyItemVO {

    private Long id;
    private String kid;
    private String alg;
    private Integer keySize;
    private String status;
    private LocalDateTime activatedTime;
    private LocalDateTime retiredTime;
    private LocalDateTime expireTime;
}
