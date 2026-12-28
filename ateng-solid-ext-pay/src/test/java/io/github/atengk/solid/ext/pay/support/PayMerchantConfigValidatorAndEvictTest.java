package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.pay.config.properties.PayProperties;
import io.github.atengk.boot.pay.config.properties.WechatMerchantProperties;
import io.github.atengk.boot.pay.core.merchant.NamedMerchantRegistry;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.provider.ExtPayMerchantConfigProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 商户配置强校验、模式切换废弃密文清理、逻辑商户键隔离与 Pub/Sub 热驱逐单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class PayMerchantConfigValidatorAndEvictTest {

    private static final String VALID_API_V3_KEY = "12345678901234567890123456789012";

    @Test
    @DisplayName("PKCS#1 私钥与非 32 字节 APIv3Key 必须被 126005 拒止")
    void shouldRejectPkcs1PrivateKeyAndInvalidApiV3Key() throws Exception {
        KeyPair kp = generateRsaKeyPair();
        PayMerchantConfigValidator validator = new PayMerchantConfigValidator(
                new SolidExtPayProperties(), new MockEnvironment());

        PayMerchantPublicConfig pub = new PayMerchantPublicConfig();
        pub.setAppId("wx123");
        pub.setMchId("1900000001");
        pub.setMerchantSerialNumber("SERIAL001");
        pub.setVerifyMode("AUTO_CERT");

        PayMerchantSecretConfig pkcs1 = new PayMerchantSecretConfig();
        pkcs1.setPrivateKeyPem("-----BEGIN RSA PRIVATE KEY-----\nMIIB\n-----END RSA PRIVATE KEY-----");
        pkcs1.setApiV3Key(VALID_API_V3_KEY);

        assertThatThrownBy(() -> validator.validateAndMerge(
                PayChannelType.WECHAT_PAY, pub, pkcs1, null, null, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("PKCS#1");

        PayMerchantSecretConfig shortV3 = new PayMerchantSecretConfig();
        shortV3.setPrivateKeyPem(toPkcs8Pem(kp));
        shortV3.setApiV3Key("short-key");

        assertThatThrownBy(() -> validator.validateAndMerge(
                PayChannelType.WECHAT_PAY, pub, shortV3, null, null, true))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID.getCode());
    }

    @Test
    @DisplayName("编辑留空保原密文；微信从 PUBLIC_KEY 切换至 AUTO_CERT 自动清除废弃平台公钥")
    void shouldMergeSecretsAndPurgeStaleWechatPublicKeyOnModeSwitch() throws Exception {
        KeyPair kp = generateRsaKeyPair();
        PayMerchantConfigValidator validator = new PayMerchantConfigValidator(
                new SolidExtPayProperties(), new MockEnvironment());

        PayMerchantPublicConfig pubKeyMode = new PayMerchantPublicConfig();
        pubKeyMode.setAppId("wx123");
        pubKeyMode.setMchId("1900000001");
        pubKeyMode.setMerchantSerialNumber("SERIAL001");
        pubKeyMode.setVerifyMode("PUBLIC_KEY");
        pubKeyMode.setWechatPayPublicKeyId("PUB_KEY_ID_1");

        PayMerchantSecretConfig initialSecret = new PayMerchantSecretConfig();
        initialSecret.setPrivateKeyPem(toPkcs8Pem(kp));
        initialSecret.setApiV3Key(VALID_API_V3_KEY);
        initialSecret.setWechatPayPublicKey(toX509PublicKeyPem(kp));

        PayMerchantConfigValidator.ValidatedConfigs created = validator.validateAndMerge(
                PayChannelType.WECHAT_PAY, pubKeyMode, initialSecret, null, null, true);
        assertThat(created.secretConfig().getWechatPayPublicKey()).isNotBlank();

        // 切换至 AUTO_CERT 且全部敏感输入框留空
        PayMerchantPublicConfig autoCertMode = new PayMerchantPublicConfig();
        autoCertMode.setAppId("wx123");
        autoCertMode.setMchId("1900000001");
        autoCertMode.setMerchantSerialNumber("SERIAL001");
        autoCertMode.setVerifyMode("AUTO_CERT");

        PayMerchantConfigValidator.ValidatedConfigs switched = validator.validateAndMerge(
                PayChannelType.WECHAT_PAY, autoCertMode, new PayMerchantSecretConfig(),
                created.secretConfig(), List.of(), false);

        assertThat(switched.secretConfig().getPrivateKeyPem()).isEqualTo(created.secretConfig().getPrivateKeyPem());
        assertThat(switched.secretConfig().getApiV3Key()).isEqualTo(VALID_API_V3_KEY);
        assertThat(switched.secretConfig().getWechatPayPublicKey()).isNull();
        assertThat(switched.publicConfig().getWechatPayPublicKeyId()).isNull();
    }

    @Test
    @DisplayName("MOCK 新增留空自动生成 32 字节 Base64URL 密钥且生成 24 位防伪回调令牌")
    void shouldAutoGenerateMockSecretAnd24CharNotifyToken() {
        PayMerchantConfigValidator validator = new PayMerchantConfigValidator(
                new SolidExtPayProperties(), new MockEnvironment());
        PayMerchantConfigValidator.ValidatedConfigs created = validator.validateAndMerge(
                PayChannelType.MOCK, new PayMerchantPublicConfig(), new PayMerchantSecretConfig(), null, null, true);

        assertThat(created.secretConfig().getMockSecret()).isNotBlank();
        assertThat(Base64.getUrlDecoder().decode(created.secretConfig().getMockSecret())).hasSize(32);
        assertThat(PayLogicalKeySupport.generateNotifyToken()).hasSize(24);
    }

    @Test
    @DisplayName("ExtPayMerchantConfigProvider 严格隔离逻辑商户键并放行停用商户在途配置")
    void shouldResolveStrictLogicalKeyAndAllowDisabledMerchantForInFlight() throws Exception {
        ExtPayMerchantMapper mapper = mock(ExtPayMerchantMapper.class);
        SolidExtPayProperties extProps = new SolidExtPayProperties();
        extProps.setPublicNotifyBaseUrl("https://pay.example.com");
        PayMerchantCodec codec = new PayMerchantCodec(extProps);
        ExtPayMerchantConfigProvider provider = new ExtPayMerchantConfigProvider(mapper, codec);

        assertThat(provider.loadWechatMerchant("raw-mch-id-no-prefix")).isEmpty();
        assertThat(provider.loadAlipayApp("default")).isEmpty();

        PayMerchantPublicConfig pub = new PayMerchantPublicConfig();
        pub.setAppId("wxApp");
        pub.setMchId("mch001");
        pub.setMerchantSerialNumber("SN1");
        pub.setVerifyMode("AUTO_CERT");
        PayMerchantSecretConfig sec = new PayMerchantSecretConfig();
        sec.setApiV3Key(VALID_API_V3_KEY);
        sec.setPrivateKeyPem(toPkcs8Pem(generateRsaKeyPair()));

        ExtPayMerchant disabled = new ExtPayMerchant();
        disabled.setTenantId(10L);
        disabled.setMerchantCode("wx-main");
        disabled.setChannelType(PayChannelType.WECHAT_PAY.name());
        disabled.setNotifyToken("abcdefghijklmnopqrstuvwx");
        disabled.setPublicConfigJson(codec.encodePublic(pub));
        disabled.setSecretConfigJson(codec.encodeSecret(sec));
        disabled.setStatus(1);
        when(mapper.selectOne(any())).thenReturn(disabled);

        Optional<WechatMerchantProperties> loaded = provider.loadWechatMerchant("extpay:t10:wx-main");
        assertThat(loaded).isPresent();
        assertThat(loaded.get().isAutoCertificate()).isTrue();
        assertThat(loaded.get().getNotifyUrl())
                .isEqualTo("https://pay.example.com/public/ext/pay/notify/wechat/abcdefghijklmnopqrstuvwx");
    }

    @Test
    @DisplayName("Pub/Sub 热驱逐过滤本实例回环消息并联动驱逐 NamedMerchantRegistry 与令牌缓存")
    @SuppressWarnings("unchecked")
    void shouldFilterSelfLoopbackAndEvictRegistryAndTokenCache() {
        NamedMerchantRegistry registry = mock(NamedMerchantRegistry.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ObjectProvider<NamedMerchantRegistry> registryProvider = mock(ObjectProvider.class);
        ObjectProvider<StringRedisTemplate> redisProvider = mock(ObjectProvider.class);
        when(registryProvider.getIfAvailable()).thenReturn(registry);
        when(redisProvider.getIfAvailable()).thenReturn(redis);

        ExtPayMerchantCacheCoordinator coordinator = new ExtPayMerchantCacheCoordinator(registryProvider, redisProvider);
        coordinator.putNotifyTokenRoute("old-tok", "extpay:t2:wx-main");

        // 同实例回环消息不得驱逐本地令牌缓存
        String selfMsg = JsonUtil.toJsonString(new ExtPayMerchantCacheCoordinator.MerchantEvictMessage(
                coordinator.getInstanceId(), 2L, "wx-main", "WECHAT_PAY", "old-tok"));
        coordinator.handleEvictMessage(selfMsg);
        assertThat(coordinator.getNotifyTokenRoute("old-tok")).isEqualTo("extpay:t2:wx-main");

        // 异实例广播消息驱逐本地令牌缓存与注册表
        String remoteMsg = JsonUtil.toJsonString(new ExtPayMerchantCacheCoordinator.MerchantEvictMessage(
                "remote-node", 2L, "wx-main", "WECHAT_PAY", "old-tok"));
        coordinator.handleEvictMessage(remoteMsg);
        assertThat(coordinator.getNotifyTokenRoute("old-tok")).isNull();
        verify(registry).evictWechatMerchant("extpay:t2:wx-main");

        // 本机发起广播同时调用 Redis convertAndSend
        coordinator.evictLocalAndBroadcast(2L, "ali-main", "ALIPAY", null);
        verify(registry).evictAlipayApp("extpay:t2:ali-main");
        verify(redis).convertAndSend(eq(ExtPayMerchantCacheCoordinator.MERCHANT_EVICT_TOPIC), any(String.class));
        assertThat(new NamedMerchantRegistry(new PayProperties()).isFallbackToDefault()).isTrue();
    }

    @Test
    @DisplayName("WECHAT_PAY appPayAppId 应去空白保存、拦截非法格式，非微信渠道自动置空")
    void shouldValidateWechatAppPayAppIdAndClearForNonWechatChannels() throws Exception {
        KeyPair kp = generateRsaKeyPair();
        PayMerchantConfigValidator validator = new PayMerchantConfigValidator(
                new SolidExtPayProperties(), new MockEnvironment());

        PayMerchantPublicConfig wechatPub = new PayMerchantPublicConfig();
        wechatPub.setAppId("wxMain001");
        wechatPub.setAppPayAppId("  wxAppPay_01.a-2  ");
        wechatPub.setMchId("1900000001");
        wechatPub.setMerchantSerialNumber("SERIAL001");
        wechatPub.setVerifyMode("AUTO_CERT");

        PayMerchantSecretConfig wechatSec = new PayMerchantSecretConfig();
        wechatSec.setPrivateKeyPem(toPkcs8Pem(kp));
        wechatSec.setApiV3Key(VALID_API_V3_KEY);

        PayMerchantConfigValidator.ValidatedConfigs validWechat = validator.validateAndMerge(
                PayChannelType.WECHAT_PAY, wechatPub, wechatSec, null, null, true);
        assertThat(validWechat.publicConfig().getAppPayAppId()).isEqualTo("wxAppPay_01.a-2");

        // 留空归 null
        wechatPub.setAppPayAppId("   ");
        PayMerchantConfigValidator.ValidatedConfigs blankWechat = validator.validateAndMerge(
                PayChannelType.WECHAT_PAY, wechatPub, wechatSec, null, null, true);
        assertThat(blankWechat.publicConfig().getAppPayAppId()).isNull();

        // 非法字符与超长（>64）均抛出 126005
        wechatPub.setAppPayAppId("_invalid_start");
        assertThatThrownBy(() -> validator.validateAndMerge(
                PayChannelType.WECHAT_PAY, wechatPub, wechatSec, null, null, true))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID.getCode());

        wechatPub.setAppPayAppId("w" + "a".repeat(64));
        assertThatThrownBy(() -> validator.validateAndMerge(
                PayChannelType.WECHAT_PAY, wechatPub, wechatSec, null, null, true))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID.getCode());

        // ALIPAY 自动置空
        PayMerchantPublicConfig alipayPub = new PayMerchantPublicConfig();
        alipayPub.setAppId("2021000000000001");
        alipayPub.setAppPayAppId("wxShouldBeCleared");
        alipayPub.setCertMode(false);
        PayMerchantSecretConfig alipaySec = new PayMerchantSecretConfig();
        alipaySec.setPrivateKey(toPkcs8Pem(kp));
        alipaySec.setAlipayPublicKey(toX509PublicKeyPem(kp));
        PayMerchantConfigValidator.ValidatedConfigs validAlipay = validator.validateAndMerge(
                PayChannelType.ALIPAY, alipayPub, alipaySec, null, null, true);
        assertThat(validAlipay.publicConfig().getAppPayAppId()).isNull();

        // MOCK 自动置空
        PayMerchantPublicConfig mockPub = new PayMerchantPublicConfig();
        mockPub.setAppPayAppId("wxShouldBeCleared");
        PayMerchantConfigValidator.ValidatedConfigs validMock = validator.validateAndMerge(
                PayChannelType.MOCK, mockPub, new PayMerchantSecretConfig(), null, null, true);
        assertThat(validMock.publicConfig().getAppPayAppId()).isNull();
    }

    private static KeyPair generateRsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static String toPkcs8Pem(KeyPair kp) {
        return "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";
    }

    private static String toX509PublicKeyPem(KeyPair kp) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(kp.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }
}
