package io.github.atengk.solid.ext.pay.model;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 支付商户非敏感公开配置模型（持久化至 {@code public_config_json}，可安全回显）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PayMerchantPublicConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 微信或支付宝应用 AppId
     */
    private String appId;

    /**
     * 微信 App 支付（移动应用）可选附加 AppId（仅 WECHAT_PAY 渠道有效，用于同商户号复用并覆写 APP 场景 appId；留空回退主 appId）
     */
    private String appPayAppId;

    /**
     * 微信直连商户号 mchId
     */
    private String mchId;

    /**
     * 微信商户 API 证书序列号
     */
    private String merchantSerialNumber;

    /**
     * 微信验签模式（PUBLIC_KEY / AUTO_CERT）
     */
    private String verifyMode;

    /**
     * 微信支付平台公钥 ID（仅 PUBLIC_KEY 模式生效）
     */
    private String wechatPayPublicKeyId;

    /**
     * 支付宝签名类型（默认 RSA2）
     */
    private String signType = "RSA2";

    /**
     * 支付宝是否启用公钥证书模式（false 普通公钥，true 公钥证书）
     */
    private Boolean certMode = Boolean.FALSE;

    /**
     * 支付宝网关地址
     */
    private String serverUrl = "https://openapi.alipay.com/gateway.do";

    /**
     * 支付宝网页支付同步回跳地址（可选）
     */
    private String returnUrl;

    /**
     * 单商户默认订单有效分钟数（MOCK 等可选覆盖）
     */
    private Integer defaultExpireMinutes;

    /**
     * 单商户异步回调基址覆写（可选，空则回退全局配置）
     */
    private String notifyBaseUrl;

    /**
     * 预留：微信服务商商户号（首期管理台不开放表单）
     */
    private String spMchId;

    /**
     * 预留：微信服务商应用 AppId（首期管理台不开放表单）
     */
    private String spAppId;

    /**
     * 预留：微信特约子商户号（首期管理台不开放表单）
     */
    private String subMchId;

    /**
     * 预留：微信特约子商户应用 AppId（首期管理台不开放表单）
     */
    private String subAppId;

    /**
     * 预留：支付宝 ISV 应用授权令牌（首期管理台不开放表单）
     */
    private String appAuthToken;
}
