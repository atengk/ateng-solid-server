package io.github.atengk.solid.ext.member.storage;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.social.config.AppleAppConfig;
import io.github.atengk.boot.social.properties.AtengSocialProperties;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.storage.guard.ExtMemberStorageProdFailFastGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ExtMemberStorageProdFailFastGuard} 生产启动期加密主密钥、Redis、共享社交高危开关与非生产端点覆写熔断单元测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class ExtMemberStorageProdFailFastGuardTest {

    private static final String VALID_32B_KEY = "12345678901234567890123456789012";

    @Test
    @DisplayName("非生产环境或扩展关闭态应当直接跳过校验")
    void shouldSkipWhenDisabledOrNonProd() {
        SolidExtMemberProperties disabledProps = new SolidExtMemberProperties();
        disabledProps.setEnabled(false);
        disabledProps.setWechatOpenBaseUrl("http://127.0.0.1:9999");
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThatCode(() -> new ExtMemberStorageProdFailFastGuard(
                disabledProps, prodEnv, new DefaultListableBeanFactory(), emptyProvider(), emptySocialProvider()).validate())
                .doesNotThrowAnyException();

        SolidExtMemberProperties enabledProps = new SolidExtMemberProperties();
        enabledProps.setEnabled(true);
        enabledProps.setWechatOpenBaseUrl("http://127.0.0.1:9999");
        enabledProps.getApple().setAllowInsecureHttp(true);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, devEnv, new DefaultListableBeanFactory(), emptyProvider(), emptySocialProvider()).validate())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("生产态密钥缺失、占位符、非法长度或缺失 StringRedisTemplate 时必须立即阻断")
    void shouldFailFastOnInvalidKeyOrMissingRedisInProd() {
        SolidExtMemberProperties enabledProps = new SolidExtMemberProperties();
        enabledProps.setEnabled(true);
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        DefaultListableBeanFactory factoryWithRedis = new DefaultListableBeanFactory();
        factoryWithRedis.registerSingleton("stringRedisTemplate", mock(StringRedisTemplate.class));

        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class);

        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", "YOUR_CRYPTO_SECRET_KEY");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class);

        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", "too-short");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class);

        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_32B_KEY);
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, new DefaultListableBeanFactory(), emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class);

        assertThatCode(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("生产态开启高危社交默认开关或配置非生产端点覆写时必须立即阻断，官方默认地址放行")
    void shouldFailFastOnDangerousSocialSwitchesAndEndpointOverridesInProd() {
        DefaultListableBeanFactory factoryWithRedis = new DefaultListableBeanFactory();
        factoryWithRedis.registerSingleton("stringRedisTemplate", mock(StringRedisTemplate.class));

        // 1. Environment 层面高危社交开关
        for (String key : new String[]{
                "ateng.boot.social.controller.enabled",
                "ateng.boot.social.session.auto-issue",
                "ateng.boot.social.oidc.allow-insecure-http"
        }) {
            MockEnvironment prodEnv = baseProdEnv().withProperty(key, "true");
            assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                    baseEnabledProps(), prodEnv, factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(key);
        }

        // 2. Bean 层面高危社交开关
        AtengSocialProperties ctrlOn = new AtengSocialProperties();
        ctrlOn.getController().setEnabled(true);
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                baseEnabledProps(), baseProdEnv(), factoryWithRedis, emptyProvider(), providerOfSocial(ctrlOn)).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ateng.boot.social.controller.enabled");

        AtengSocialProperties autoIssueOn = new AtengSocialProperties();
        autoIssueOn.getSession().setAutoIssue(true);
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                baseEnabledProps(), baseProdEnv(), factoryWithRedis, emptyProvider(), providerOfSocial(autoIssueOn)).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ateng.boot.social.session.auto-issue");

        AtengSocialProperties oidcInsecure = new AtengSocialProperties();
        oidcInsecure.getOidc().setAllowInsecureHttp(true);
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                baseEnabledProps(), baseProdEnv(), factoryWithRedis, emptyProvider(), providerOfSocial(oidcInsecure)).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ateng.boot.social.oidc.allow-insecure-http");

        // 3. 微信开放平台与 Apple 非生产端点覆写
        SolidExtMemberProperties wxOverride = baseEnabledProps();
        wxOverride.setWechatOpenBaseUrl("http://127.0.0.1:18080");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                wxOverride, baseProdEnv(), factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("wechat-open-base-url");

        SolidExtMemberProperties appleInsecure = baseEnabledProps();
        appleInsecure.getApple().setAllowInsecureHttp(true);
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                appleInsecure, baseProdEnv(), factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("apple.allow-insecure-http");

        SolidExtMemberProperties appleIssuerOverride = baseEnabledProps();
        appleIssuerOverride.getApple().setIssuerUri("https://mock.apple.local");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                appleIssuerOverride, baseProdEnv(), factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("issuer-uri");

        SolidExtMemberProperties appleJwksOverride = baseEnabledProps();
        appleJwksOverride.getApple().setJwksUri("https://mock.apple.local/keys");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                appleJwksOverride, baseProdEnv(), factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jwks-uri");

        SolidExtMemberProperties appleTokenOverride = baseEnabledProps();
        appleTokenOverride.getApple().setTokenUri("https://mock.apple.local/token");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                appleTokenOverride, baseProdEnv(), factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("token-uri");

        SolidExtMemberProperties appleRevokeOverride = baseEnabledProps();
        appleRevokeOverride.getApple().setRevocationUri("https://mock.apple.local/revoke");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                appleRevokeOverride, baseProdEnv(), factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("revocation-uri");

        // 4. 显式填写官方默认 Apple 端点应当放行
        SolidExtMemberProperties officialDefaults = baseEnabledProps();
        officialDefaults.getApple().setIssuerUri(AppleAppConfig.DEFAULT_ISSUER_URI);
        officialDefaults.getApple().setJwksUri(AppleAppConfig.DEFAULT_JWKS_URI);
        officialDefaults.getApple().setTokenUri(AppleAppConfig.DEFAULT_TOKEN_URI);
        officialDefaults.getApple().setRevocationUri(AppleAppConfig.DEFAULT_REVOCATION_URI);
        assertThatCode(() -> new ExtMemberStorageProdFailFastGuard(
                officialDefaults, baseProdEnv(), factoryWithRedis, emptyProvider(), emptySocialProvider()).validate())
                .doesNotThrowAnyException();
    }

    private static SolidExtMemberProperties baseEnabledProps() {
        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        return props;
    }

    private static MockEnvironment baseProdEnv() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        env.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_32B_KEY);
        return env;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MybatisPlusProperties> emptyProvider() {
        ObjectProvider<MybatisPlusProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AtengSocialProperties> emptySocialProvider() {
        ObjectProvider<AtengSocialProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AtengSocialProperties> providerOfSocial(AtengSocialProperties props) {
        ObjectProvider<AtengSocialProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(props);
        return provider;
    }
}
