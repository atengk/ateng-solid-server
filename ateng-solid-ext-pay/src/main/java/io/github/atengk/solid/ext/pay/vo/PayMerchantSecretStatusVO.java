package io.github.atengk.solid.ext.pay.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 支付商户敏感凭据配置状态与不可逆掩码摘要视图（严禁包含任何明文私钥或密钥）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class PayMerchantSecretStatusVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private boolean privateKeyPemConfigured;
    private String privateKeyPemMasked;
    private boolean apiV3KeyConfigured;
    private String apiV3KeyMasked;
    private boolean wechatPayPublicKeyConfigured;
    private String wechatPayPublicKeyMasked;
    private boolean privateKeyConfigured;
    private String privateKeyMasked;
    private boolean alipayPublicKeyConfigured;
    private String alipayPublicKeyMasked;
    private boolean appCertConfigured;
    private boolean alipayCertConfigured;
    private boolean alipayRootCertConfigured;
    private boolean mockSecretConfigured;
    private String mockSecretMasked;
}
