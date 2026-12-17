package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.vo.PayMerchantDetailVO;
import io.github.atengk.solid.ext.pay.vo.PayMerchantOptionVO;
import io.github.atengk.solid.ext.pay.vo.PayMerchantPageItemVO;
import io.github.atengk.solid.ext.pay.vo.PayMerchantSecretStatusVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

/**
 * 支付商户双列 JSON 编解码与严格脱敏视图转换器。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class PayMerchantCodec {

    private final SolidExtPayProperties properties;

    public String encodePublic(PayMerchantPublicConfig config) {
        return JsonUtil.toJsonString(config != null ? config : new PayMerchantPublicConfig());
    }

    public String encodeSecret(PayMerchantSecretConfig config) {
        return JsonUtil.toJsonString(config != null ? config : new PayMerchantSecretConfig());
    }

    public PayMerchantPublicConfig decodePublic(String json) {
        if (!StringUtils.hasText(json)) {
            return new PayMerchantPublicConfig();
        }
        PayMerchantPublicConfig parsed = JsonUtil.parseObject(json, PayMerchantPublicConfig.class);
        return parsed != null ? parsed : new PayMerchantPublicConfig();
    }

    public PayMerchantSecretConfig decodeSecret(String json) {
        if (!StringUtils.hasText(json)) {
            return new PayMerchantSecretConfig();
        }
        PayMerchantSecretConfig parsed = JsonUtil.parseObject(json, PayMerchantSecretConfig.class);
        return parsed != null ? parsed : new PayMerchantSecretConfig();
    }

    /**
     * 计算商户生效的完整异步回调地址（优先取单商户覆写基址，否则取全局配置）。
     *
     * @param entity 商户实体
     * @param pub    公开配置
     * @return 只读完整回调 URL
     */
    public String resolveNotifyUrl(ExtPayMerchant entity, PayMerchantPublicConfig pub) {
        String baseUrl = StringUtils.hasText(pub.getNotifyBaseUrl())
                ? pub.getNotifyBaseUrl()
                : properties.getPublicNotifyBaseUrl();
        PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(entity.getChannelType());
        return PayLogicalKeySupport.buildNotifyUrl(baseUrl, channelType, entity.getNotifyToken());
    }

    public PayMerchantPageItemVO toPageItemVO(ExtPayMerchant entity) {
        PayMerchantPublicConfig pub = decodePublic(entity.getPublicConfigJson());
        PayMerchantSecretConfig sec = decodeSecret(entity.getSecretConfigJson());
        return PayMerchantPageItemVO.builder()
                .id(entity.getId())
                .merchantName(entity.getMerchantName())
                .merchantCode(entity.getMerchantCode())
                .channelType(entity.getChannelType())
                .appId(entity.getAppId())
                .externalMchId(entity.getExternalMchId())
                .verifyMode(resolveModeLabel(entity.getChannelType(), pub))
                .notifyUrl(resolveNotifyUrl(entity, pub))
                .notifyTokenMasked(PayLogicalKeySupport.maskSecret(entity.getNotifyToken()))
                .isDefault(Integer.valueOf(1).equals(entity.getIsDefault()))
                .enabled(Integer.valueOf(0).equals(entity.getStatus()))
                .secretStatus(toSecretStatusVO(sec))
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    public PayMerchantDetailVO toDetailVO(ExtPayMerchant entity) {
        PayMerchantPublicConfig pub = decodePublic(entity.getPublicConfigJson());
        PayMerchantSecretConfig sec = decodeSecret(entity.getSecretConfigJson());
        return PayMerchantDetailVO.builder()
                .id(entity.getId())
                .merchantName(entity.getMerchantName())
                .merchantCode(entity.getMerchantCode())
                .channelType(entity.getChannelType())
                .appId(entity.getAppId())
                .externalMchId(entity.getExternalMchId())
                .verifyMode(resolveModeLabel(entity.getChannelType(), pub))
                .notifyUrl(resolveNotifyUrl(entity, pub))
                .notifyTokenMasked(PayLogicalKeySupport.maskSecret(entity.getNotifyToken()))
                .publicConfig(pub)
                .secretStatus(toSecretStatusVO(sec))
                .isDefault(Integer.valueOf(1).equals(entity.getIsDefault()))
                .enabled(Integer.valueOf(0).equals(entity.getStatus()))
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    public PayMerchantOptionVO toOptionVO(ExtPayMerchant entity) {
        return new PayMerchantOptionVO(
                entity.getId(),
                entity.getMerchantCode(),
                entity.getMerchantName(),
                entity.getChannelType(),
                Integer.valueOf(1).equals(entity.getIsDefault())
        );
    }

    private static PayMerchantSecretStatusVO toSecretStatusVO(PayMerchantSecretConfig sec) {
        return PayMerchantSecretStatusVO.builder()
                .privateKeyPemConfigured(StringUtils.hasText(sec.getPrivateKeyPem()))
                .privateKeyPemMasked(PayLogicalKeySupport.maskSecret(sec.getPrivateKeyPem()))
                .apiV3KeyConfigured(StringUtils.hasText(sec.getApiV3Key()))
                .apiV3KeyMasked(PayLogicalKeySupport.maskSecret(sec.getApiV3Key()))
                .wechatPayPublicKeyConfigured(StringUtils.hasText(sec.getWechatPayPublicKey()))
                .wechatPayPublicKeyMasked(PayLogicalKeySupport.maskSecret(sec.getWechatPayPublicKey()))
                .privateKeyConfigured(StringUtils.hasText(sec.getPrivateKey()))
                .privateKeyMasked(PayLogicalKeySupport.maskSecret(sec.getPrivateKey()))
                .alipayPublicKeyConfigured(StringUtils.hasText(sec.getAlipayPublicKey()))
                .alipayPublicKeyMasked(PayLogicalKeySupport.maskSecret(sec.getAlipayPublicKey()))
                .appCertConfigured(StringUtils.hasText(sec.getAppCertContent()))
                .alipayCertConfigured(StringUtils.hasText(sec.getAlipayCertContent()))
                .alipayRootCertConfigured(StringUtils.hasText(sec.getAlipayRootCertContent()))
                .mockSecretConfigured(StringUtils.hasText(sec.getMockSecret()))
                .mockSecretMasked(PayLogicalKeySupport.maskSecret(sec.getMockSecret()))
                .build();
    }

    private static String resolveModeLabel(String channelType, PayMerchantPublicConfig pub) {
        if (PayChannelType.WECHAT_PAY.name().equals(channelType)) {
            return StringUtils.hasText(pub.getVerifyMode())
                    ? pub.getVerifyMode()
                    : PayMerchantConfigValidator.WECHAT_VERIFY_PUBLIC_KEY;
        }
        if (PayChannelType.ALIPAY.name().equals(channelType)) {
            return Boolean.TRUE.equals(pub.getCertMode()) ? "CERT" : "PUBLIC_KEY";
        }
        return "MOCK_HMAC";
    }
}
