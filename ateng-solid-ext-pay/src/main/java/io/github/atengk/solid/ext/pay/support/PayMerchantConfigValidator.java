package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 支付商户公开配置与敏感凭据强校验及合并清洗器。
 * <p>
 * 强制校验 PKCS#8 RSA 私钥（显式拦截 PKCS#1）、32 字节微信 APIv3 密钥、X.509 公钥与 PEM 证书，
 * 并在验签/证书模式切换后主动擦除废弃模式的旧密文，避免底座分支误判。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class PayMerchantConfigValidator {

    public static final String WECHAT_VERIFY_PUBLIC_KEY = "PUBLIC_KEY";
    public static final String WECHAT_VERIFY_AUTO_CERT = "AUTO_CERT";
    private static final Pattern APP_PAY_APP_ID_PATTERN =
            Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$");

    private final SolidExtPayProperties properties;
    private final Environment environment;

    /**
     * 校验非生产限制并合并、清洗、强校验新增或编辑后的商户双列配置。
     *
     * @param channelType       支付渠道类型
     * @param incomingPublic    本次提交的公开配置
     * @param incomingSecret    本次提交的敏感凭据增量（编辑态留空保持原值）
     * @param existingSecret    历史已存敏感凭据（新增传 {@code null}）
     * @param clearSecretFields 编辑态请求显式清除的敏感字段名集合
     * @param isCreate          是否新增场景
     * @return 规范化且已完成旧密文擦除的双列配置
     */
    public ValidatedConfigs validateAndMerge(
            PayChannelType channelType,
            PayMerchantPublicConfig incomingPublic,
            PayMerchantSecretConfig incomingSecret,
            PayMerchantSecretConfig existingSecret,
            Collection<String> clearSecretFields,
            boolean isCreate
    ) {
        if (channelType == PayChannelType.MOCK
                && PayLogicalKeySupport.isProductionProfile(environment)
                && !properties.isAllowMockInProd()) {
            throw new BusinessException(ExtPayResultCode.PAY_MOCK_FORBIDDEN_IN_PROD);
        }

        PayMerchantPublicConfig publicCfg = copyAndNormalizePublic(incomingPublic);
        PayMerchantSecretConfig mergedSecret = mergeSecrets(existingSecret, incomingSecret, clearSecretFields);

        switch (channelType) {
            case WECHAT_PAY -> validateWechat(publicCfg, mergedSecret);
            case ALIPAY -> validateAlipay(publicCfg, mergedSecret);
            case MOCK -> validateMock(publicCfg, mergedSecret, isCreate);
        }
        return new ValidatedConfigs(publicCfg, mergedSecret);
    }

    /**
     * 合并历史敏感凭据与增量输入，处理留空保留与显式清除。
     *
     * @param existing    历史已存密文配置
     * @param incoming    本次提交增量
     * @param clearFields 显式清除的字段名集合
     * @return 合并后的敏感配置
     */
    public PayMerchantSecretConfig mergeSecrets(
            PayMerchantSecretConfig existing,
            PayMerchantSecretConfig incoming,
            Collection<String> clearFields
    ) {
        PayMerchantSecretConfig base = existing != null ? existing : new PayMerchantSecretConfig();
        PayMerchantSecretConfig patch = incoming != null ? incoming : new PayMerchantSecretConfig();
        Set<String> clears = new HashSet<>();
        if (clearFields != null) {
            for (String field : clearFields) {
                String trimmed = PayLogicalKeySupport.trimToNull(field);
                if (trimmed != null) {
                    clears.add(trimmed);
                }
            }
        }

        PayMerchantSecretConfig result = new PayMerchantSecretConfig();
        result.setPrivateKeyPem(mergeField("privateKeyPem", base.getPrivateKeyPem(), patch.getPrivateKeyPem(), clears));
        result.setApiV3Key(mergeField("apiV3Key", base.getApiV3Key(), patch.getApiV3Key(), clears));
        result.setWechatPayPublicKey(mergeField(
                "wechatPayPublicKey", base.getWechatPayPublicKey(), patch.getWechatPayPublicKey(), clears));
        result.setPrivateKey(mergeField("privateKey", base.getPrivateKey(), patch.getPrivateKey(), clears));
        result.setAlipayPublicKey(mergeField(
                "alipayPublicKey", base.getAlipayPublicKey(), patch.getAlipayPublicKey(), clears));
        result.setAppCertContent(mergeField(
                "appCertContent", base.getAppCertContent(), patch.getAppCertContent(), clears));
        result.setAlipayCertContent(mergeField(
                "alipayCertContent", base.getAlipayCertContent(), patch.getAlipayCertContent(), clears));
        result.setAlipayRootCertContent(mergeField(
                "alipayRootCertContent", base.getAlipayRootCertContent(), patch.getAlipayRootCertContent(), clears));
        result.setMockSecret(mergeField("mockSecret", base.getMockSecret(), patch.getMockSecret(), clears));
        return result;
    }

    private void validateWechat(PayMerchantPublicConfig pub, PayMerchantSecretConfig sec) {
        requirePublicField(pub.getAppId(), "微信应用 appId 不能为空");
        if (pub.getAppPayAppId() != null && !APP_PAY_APP_ID_PATTERN.matcher(pub.getAppPayAppId()).matches()) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    "微信 App 支付附加 appPayAppId 格式不合法（须以字母或数字开头，仅限字母/数字/点/下划线/连字符，长度 1~64）");
        }
        requirePublicField(pub.getMchId(), "微信直连商户号 mchId 不能为空");
        requirePublicField(pub.getMerchantSerialNumber(), "微信商户证书序列号 merchantSerialNumber 不能为空");

        String verifyMode = pub.getVerifyMode() != null
                ? pub.getVerifyMode().toUpperCase(Locale.ROOT)
                : WECHAT_VERIFY_PUBLIC_KEY;
        if (!WECHAT_VERIFY_PUBLIC_KEY.equals(verifyMode) && !WECHAT_VERIFY_AUTO_CERT.equals(verifyMode)) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    "不支持的微信验签模式: " + verifyMode + "（仅支持 PUBLIC_KEY 或 AUTO_CERT）");
        }
        pub.setVerifyMode(verifyMode);

        requireSecretField(sec.getPrivateKeyPem(), "微信商户私钥 privateKeyPem 不能为空");
        validatePkcs8PrivateKey(sec.getPrivateKeyPem(), "微信商户私钥");

        requireSecretField(sec.getApiV3Key(), "微信 APIv3 密钥 apiV3Key 不能为空");
        if (sec.getApiV3Key().getBytes(StandardCharsets.UTF_8).length != 32) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    "微信 APIv3 密钥长度必须严格为 32 字节");
        }

        if (WECHAT_VERIFY_PUBLIC_KEY.equals(verifyMode)) {
            requirePublicField(pub.getWechatPayPublicKeyId(), "平台公钥模式必填 wechatPayPublicKeyId");
            requireSecretField(sec.getWechatPayPublicKey(), "平台公钥模式必填 wechatPayPublicKey");
            validateRsaPublicKey(sec.getWechatPayPublicKey(), "微信支付平台公钥");
        } else {
            // 切换为自动平台证书模式后主动擦除平台公钥，防止底座 hasPublicKey() 分支误判
            pub.setWechatPayPublicKeyId(null);
            sec.setWechatPayPublicKey(null);
        }

        // 清理无关渠道残留密文
        sec.setPrivateKey(null);
        sec.setAlipayPublicKey(null);
        sec.setAppCertContent(null);
        sec.setAlipayCertContent(null);
        sec.setAlipayRootCertContent(null);
        sec.setMockSecret(null);
    }

    private void validateAlipay(PayMerchantPublicConfig pub, PayMerchantSecretConfig sec) {
        requirePublicField(pub.getAppId(), "支付宝应用 appId 不能为空");
        pub.setAppPayAppId(null);
        if (pub.getSignType() == null) {
            pub.setSignType("RSA2");
        }
        if (pub.getServerUrl() == null) {
            pub.setServerUrl("https://openapi.alipay.com/gateway.do");
        }
        boolean certMode = Boolean.TRUE.equals(pub.getCertMode());
        pub.setCertMode(certMode);

        requireSecretField(sec.getPrivateKey(), "支付宝应用私钥 privateKey 不能为空");
        validatePkcs8PrivateKey(sec.getPrivateKey(), "支付宝应用私钥");

        if (certMode) {
            requireSecretField(sec.getAppCertContent(), "公钥证书模式必填 appCertContent");
            requireSecretField(sec.getAlipayCertContent(), "公钥证书模式必填 alipayCertContent");
            requireSecretField(sec.getAlipayRootCertContent(), "公钥证书模式必填 alipayRootCertContent");
            validateX509CertificatePem(sec.getAppCertContent(), "支付宝应用公钥证书");
            validateX509CertificatePem(sec.getAlipayCertContent(), "支付宝公钥证书");
            validateX509CertificatePem(sec.getAlipayRootCertContent(), "支付宝根证书");
            // 切换为公钥证书模式后主动清除旧的普通支付宝公钥
            sec.setAlipayPublicKey(null);
        } else {
            requireSecretField(sec.getAlipayPublicKey(), "普通公钥模式必填 alipayPublicKey");
            validateRsaPublicKey(sec.getAlipayPublicKey(), "支付宝公钥");
            // 切换为普通公钥模式后主动清除旧的三份证书内容
            sec.setAppCertContent(null);
            sec.setAlipayCertContent(null);
            sec.setAlipayRootCertContent(null);
        }

        // 清理无关渠道残留密文
        sec.setPrivateKeyPem(null);
        sec.setApiV3Key(null);
        sec.setWechatPayPublicKey(null);
        sec.setMockSecret(null);
    }

    private void validateMock(PayMerchantPublicConfig pub, PayMerchantSecretConfig sec, boolean isCreate) {
        pub.setAppPayAppId(null);
        if (pub.getDefaultExpireMinutes() != null
                && (pub.getDefaultExpireMinutes() < 5 || pub.getDefaultExpireMinutes() > 1440)) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    "MOCK 默认订单有效期必须在 5 ~ 1440 分钟之间");
        }
        if (sec.getMockSecret() == null) {
            if (isCreate) {
                sec.setMockSecret(PayLogicalKeySupport.generateMockSecret());
            } else {
                throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_MISSING,
                        "MOCK 签名密钥 mockSecret 不能为空");
            }
        }
        sec.setPrivateKeyPem(null);
        sec.setApiV3Key(null);
        sec.setWechatPayPublicKey(null);
        sec.setPrivateKey(null);
        sec.setAlipayPublicKey(null);
        sec.setAppCertContent(null);
        sec.setAlipayCertContent(null);
        sec.setAlipayRootCertContent(null);
    }

    private static void validatePkcs8PrivateKey(String rawKey, String label) {
        if (rawKey.contains("-----BEGIN RSA PRIVATE KEY-----")) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    label + "不支持 PKCS#1（BEGIN RSA PRIVATE KEY）格式，请转换为 PKCS#8（BEGIN PRIVATE KEY）格式");
        }
        String base64Body = rawKey
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        try {
            byte[] der = Base64.getDecoder().decode(base64Body);
            KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception ex) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    label + "不是合法的 PKCS#8 RSA 私钥", ex);
        }
    }

    private static void validateRsaPublicKey(String rawKey, String label) {
        if (rawKey.contains("-----BEGIN CERTIFICATE-----")) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    label + "应传入 X.509 公钥内容，而非证书文件（证书请切换至证书模式）");
        }
        String base64Body = rawKey
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        try {
            byte[] der = Base64.getDecoder().decode(base64Body);
            KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception ex) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    label + "不是合法的 X.509 SubjectPublicKeyInfo RSA 公钥", ex);
        }
    }

    private static void validateX509CertificatePem(String rawPem, String label) {
        if (!rawPem.contains("-----BEGIN CERTIFICATE-----") || !rawPem.contains("-----END CERTIFICATE-----")) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    label + "必须是完整的 X.509 PEM 证书文本（需包含 BEGIN/END CERTIFICATE 标头）");
        }
        try (ByteArrayInputStream in = new ByteArrayInputStream(rawPem.getBytes(StandardCharsets.UTF_8))) {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            X509Certificate cert = (X509Certificate) factory.generateCertificate(in);
            if (cert == null) {
                throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                        label + "解析结果为空");
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    label + " X.509 PEM 证书解析失败", ex);
        }
    }

    private static PayMerchantPublicConfig copyAndNormalizePublic(PayMerchantPublicConfig incoming) {
        PayMerchantPublicConfig src = incoming != null ? incoming : new PayMerchantPublicConfig();
        PayMerchantPublicConfig target = new PayMerchantPublicConfig();
        target.setAppId(PayLogicalKeySupport.trimToNull(src.getAppId()));
        target.setAppPayAppId(PayLogicalKeySupport.trimToNull(src.getAppPayAppId()));
        target.setMchId(PayLogicalKeySupport.trimToNull(src.getMchId()));
        target.setMerchantSerialNumber(PayLogicalKeySupport.trimToNull(src.getMerchantSerialNumber()));
        target.setVerifyMode(PayLogicalKeySupport.trimToNull(src.getVerifyMode()));
        target.setWechatPayPublicKeyId(PayLogicalKeySupport.trimToNull(src.getWechatPayPublicKeyId()));
        target.setSignType(PayLogicalKeySupport.trimToNull(src.getSignType()));
        target.setCertMode(Boolean.TRUE.equals(src.getCertMode()));
        target.setServerUrl(PayLogicalKeySupport.trimToNull(src.getServerUrl()));
        target.setReturnUrl(PayLogicalKeySupport.trimToNull(src.getReturnUrl()));
        target.setDefaultExpireMinutes(src.getDefaultExpireMinutes());
        target.setNotifyBaseUrl(PayLogicalKeySupport.trimToNull(src.getNotifyBaseUrl()));
        target.setSpMchId(PayLogicalKeySupport.trimToNull(src.getSpMchId()));
        target.setSpAppId(PayLogicalKeySupport.trimToNull(src.getSpAppId()));
        target.setSubMchId(PayLogicalKeySupport.trimToNull(src.getSubMchId()));
        target.setSubAppId(PayLogicalKeySupport.trimToNull(src.getSubAppId()));
        target.setAppAuthToken(PayLogicalKeySupport.trimToNull(src.getAppAuthToken()));
        return target;
    }

    private static String mergeField(String fieldName, String oldValue, String newValue, Set<String> clears) {
        String trimmedNew = PayLogicalKeySupport.trimToNull(newValue);
        if (trimmedNew != null) {
            return trimmedNew;
        }
        if (clears.contains(fieldName)) {
            return null;
        }
        return PayLogicalKeySupport.trimToNull(oldValue);
    }

    private static void requirePublicField(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID, message);
        }
    }

    private static void requireSecretField(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_MISSING, message);
        }
    }

    /**
     * 校验与合并后的双列配置快照。
     *
     * @param publicConfig 规范化公开配置
     * @param secretConfig 规范化敏感凭据配置（已擦除废弃模式残留）
     */
    public record ValidatedConfigs(PayMerchantPublicConfig publicConfig, PayMerchantSecretConfig secretConfig) {
    }
}
