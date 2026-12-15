package io.github.atengk.solid.ext.sso.server.storage.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 平台全局托管 JWK 签名密钥持久层实体（映射 {@code ext_sso_jwk_key}，无租户列且无软删，经 {@code TenantIgnoreTableProvider} 豁免）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = "privateKeyPem")
@TableName(value = "ext_sso_jwk_key", autoResultMap = true)
public class ExtSsoJwkKey extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * RFC 7638 SHA-256 Thumbprint 密钥标识
     */
    private String kid;

    /**
     * JWS 签名算法（固定 {@code RS256}）
     */
    private String alg;

    /**
     * RSA 密钥位长（默认 2048）
     */
    private Integer keySize;

    /**
     * X.509 公钥 PEM
     */
    private String publicKeyPem;

    /**
     * PKCS#8 私钥 PEM（随机 IV AES 密文存储，解密失败立即 Fail-Fast 且永不出进程）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String privateKeyPem;

    /**
     * 生命周期状态（{@code ACTIVE} / {@code RETIRED_VERIFY_ONLY} / {@code EXPIRED}）
     */
    private String status;

    /**
     * 激活时间
     */
    private LocalDateTime activatedTime;

    /**
     * 转入宽限验签态时间
     */
    private LocalDateTime retiredTime;

    /**
     * 宽限到期或提前退役时间
     */
    private LocalDateTime expireTime;
}
