package io.github.atengk.solid.ext.pay.provider;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.pay.config.properties.AlipayAppProperties;
import io.github.atengk.boot.pay.config.properties.WechatMerchantProperties;
import io.github.atengk.boot.pay.spi.PayMerchantConfigProvider;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import io.github.atengk.solid.ext.pay.support.PayMerchantConfigValidator;
import lombok.RequiredArgsConstructor;

import java.util.Optional;

/**
 * 基于数据库加密托管的多租户动态商户配置供给器（实现底座 {@link PayMerchantConfigProvider}）。
 * <p>
 * 仅解析规范逻辑商户键 {@code extpay:t{tenantId}:{merchantCode}}（零跨租户兜底）；
 * 查询时不过滤 {@code status=0}，保障停用商户已产生的在途订单继续完成回调验签、查单、关单、退款与对账闭环，
 * 新收单停用拦截由交易入口显式守门。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtPayMerchantConfigProvider implements PayMerchantConfigProvider {

    private final ExtPayMerchantMapper merchantMapper;
    private final PayMerchantCodec merchantCodec;

    @Override
    public Optional<WechatMerchantProperties> loadWechatMerchant(String merchantKey) {
        Optional<ExtPayMerchant> found = loadByLogicalKey(merchantKey, PayChannelType.WECHAT_PAY);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ExtPayMerchant entity = found.get();
        PayMerchantPublicConfig pub = merchantCodec.decodePublic(entity.getPublicConfigJson());
        PayMerchantSecretConfig sec = merchantCodec.decodeSecret(entity.getSecretConfigJson());

        WechatMerchantProperties props = new WechatMerchantProperties();
        props.setAppId(pub.getAppId());
        props.setMchId(pub.getMchId());
        props.setMerchantSerialNumber(pub.getMerchantSerialNumber());
        props.setPrivateKeyPem(sec.getPrivateKeyPem());
        props.setApiV3Key(sec.getApiV3Key());
        props.setNotifyUrl(merchantCodec.resolveNotifyUrl(entity, pub));

        boolean usePublicKey = PayMerchantConfigValidator.WECHAT_VERIFY_PUBLIC_KEY.equalsIgnoreCase(pub.getVerifyMode());
        if (usePublicKey) {
            props.setAutoCertificate(false);
            props.setWechatPayPublicKeyId(pub.getWechatPayPublicKeyId());
            props.setWechatPayPublicKey(sec.getWechatPayPublicKey());
        } else {
            props.setAutoCertificate(true);
            props.setWechatPayPublicKeyId(null);
            props.setWechatPayPublicKey(null);
        }
        props.setSpMchId(pub.getSpMchId());
        props.setSpAppId(pub.getSpAppId());
        props.setSubMchId(pub.getSubMchId());
        props.setSubAppId(pub.getSubAppId());
        return Optional.of(props);
    }

    @Override
    public Optional<AlipayAppProperties> loadAlipayApp(String merchantKey) {
        Optional<ExtPayMerchant> found = loadByLogicalKey(merchantKey, PayChannelType.ALIPAY);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ExtPayMerchant entity = found.get();
        PayMerchantPublicConfig pub = merchantCodec.decodePublic(entity.getPublicConfigJson());
        PayMerchantSecretConfig sec = merchantCodec.decodeSecret(entity.getSecretConfigJson());

        AlipayAppProperties props = new AlipayAppProperties();
        props.setAppId(pub.getAppId());
        props.setPrivateKey(sec.getPrivateKey());
        props.setSignType(pub.getSignType() != null ? pub.getSignType() : "RSA2");
        props.setServerUrl(pub.getServerUrl() != null ? pub.getServerUrl() : "https://openapi.alipay.com/gateway.do");
        props.setReturnUrl(pub.getReturnUrl());
        props.setNotifyUrl(merchantCodec.resolveNotifyUrl(entity, pub));
        props.setAppAuthToken(pub.getAppAuthToken());

        boolean certMode = Boolean.TRUE.equals(pub.getCertMode());
        props.setCertMode(certMode);
        if (certMode) {
            // PayKeyLoader 原生支持直接传入行内 PEM 文本
            props.setAppCertPath(sec.getAppCertContent());
            props.setAlipayCertPath(sec.getAlipayCertContent());
            props.setAlipayRootCertPath(sec.getAlipayRootCertContent());
            props.setAlipayPublicKey(null);
        } else {
            props.setAlipayPublicKey(sec.getAlipayPublicKey());
            props.setAppCertPath(null);
            props.setAlipayCertPath(null);
            props.setAlipayRootCertPath(null);
        }
        return Optional.of(props);
    }

    private Optional<ExtPayMerchant> loadByLogicalKey(String logicalKey, PayChannelType expectedChannel) {
        Optional<PayLogicalKeySupport.ParsedLogicalKey> parsed = PayLogicalKeySupport.parseLogicalKey(logicalKey);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        PayLogicalKeySupport.ParsedLogicalKey key = parsed.get();
        ExtPayMerchant entity = TenantContextHolder.runWithTenant(key.tenantId(), () -> merchantMapper.selectOne(
                Wrappers.<ExtPayMerchant>lambdaQuery()
                        .eq(ExtPayMerchant::getTenantId, key.tenantId())
                        .eq(ExtPayMerchant::getMerchantCode, key.merchantCode())
                        .eq(ExtPayMerchant::getChannelType, expectedChannel.name())
                        .last("LIMIT 1")
        ));
        return Optional.ofNullable(entity);
    }
}
