package io.github.atengk.solid.ext.pay.model;

import lombok.Data;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 支付商户敏感凭据配置模型（经 {@code StrictEncryptTypeHandler} 加密存储于 {@code secret_config_json}，永不明文回传）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@ToString(doNotUseGetters = true, onlyExplicitlyIncluded = true)
public class PayMerchantSecretConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 微信商户 API PKCS#8 私钥 PEM
     */
    private String privateKeyPem;

    /**
     * 微信 APIv3 密钥（严格 32 字节）
     */
    private String apiV3Key;

    /**
     * 微信支付平台公钥 PEM（PUBLIC_KEY 模式必填，切换 AUTO_CERT 时清除）
     */
    private String wechatPayPublicKey;

    /**
     * 支付宝应用 PKCS#8 私钥
     */
    private String privateKey;

    /**
     * 支付宝公钥（普通公钥模式必填，切换 certMode=true 时清除）
     */
    private String alipayPublicKey;

    /**
     * 支付宝应用公钥证书 PEM 内容（certMode=true 必填，切换普通公钥时清除）
     */
    private String appCertContent;

    /**
     * 支付宝公钥证书 PEM 内容（certMode=true 必填，切换普通公钥时清除）
     */
    private String alipayCertContent;

    /**
     * 支付宝根证书 PEM 内容（certMode=true 必填，切换普通公钥时清除）
     */
    private String alipayRootCertContent;

    /**
     * MOCK 通道回调 HMAC-SHA256 签名密钥（创建留空自动生成 32 字节安全随机 Base64URL 密钥）
     */
    private String mockSecret;
}
