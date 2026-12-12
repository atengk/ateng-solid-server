package io.github.atengk.solid.ext.open.platform;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.web.idempotent.store.IdempotentKeyStore;
import io.github.atengk.boot.web.idempotent.store.InMemoryIdempotentKeyStore;
import io.github.atengk.boot.web.idempotent.store.RedisIdempotentKeyStore;
import io.github.atengk.boot.web.ratelimit.store.InMemoryRateLimiterStore;
import io.github.atengk.boot.web.ratelimit.store.RateLimiterStore;
import io.github.atengk.boot.web.ratelimit.store.RedisRateLimiterStore;
import io.github.atengk.boot.webhook.properties.WebhookProperties;
import io.github.atengk.solid.ext.open.platform.guard.ExtOpenPlatformProdFailFastGuard;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtOpenPlatformProdFailFastGuard} 生产环境安全基线启动期 Fail-Fast 防呆守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ExtOpenPlatformProdFailFastGuardTest {

    private static final String VALID_32B_KEY = "ateng-solid-prod-secret-key-32bs";

    @Test
    @DisplayName("非生产 Profile 或关闭态下自动放行")
    void shouldBypassWhenDisabledOrNonProdProfile() {
        SolidExtOpenPlatformProperties disabledProps = new SolidExtOpenPlatformProperties();
        disabledProps.setEnabled(false);
        MockEnvironment prodEnv = new MockEnvironment().withProperty("ateng.boot.mybatis-plus.crypto.secret-key", "");
        prodEnv.setActiveProfiles("prod");
        ExtOpenPlatformProdFailFastGuard disabledGuard = buildGuard(disabledProps, prodEnv, new StaticListableBeanFactory());
        assertThatCode(disabledGuard::validate).doesNotThrowAnyException();

        SolidExtOpenPlatformProperties enabledProps = new SolidExtOpenPlatformProperties();
        enabledProps.setEnabled(true);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        ExtOpenPlatformProdFailFastGuard devGuard = buildGuard(enabledProps, devEnv, new StaticListableBeanFactory());
        assertThatCode(devGuard::validate).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("生产环境全量满足 Redis 分布式存储、合规加密密钥、HTTPS 与私网禁白名单时正常放行")
    void shouldPassWhenAllProdSafetyInvariantsSatisfied() {
        StaticListableBeanFactory bf = createCompliantProdBeanFactory(VALID_32B_KEY, true, true, List.of(), List.of());
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod-cn");

        SolidExtOpenPlatformProperties props = new SolidExtOpenPlatformProperties();
        props.setEnabled(true);

        ExtOpenPlatformProdFailFastGuard guard = buildGuard(props, prodEnv, bf);
        assertThatCode(guard::validate).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("生产环境支持 Base64 编码的 32 字节加密密钥")
    void shouldAcceptBase64EncodedCryptoKeyInProd() {
        String base64Key = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
        StaticListableBeanFactory bf = createCompliantProdBeanFactory(base64Key, true, true, List.of(), List.of());
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("production");

        SolidExtOpenPlatformProperties props = new SolidExtOpenPlatformProperties();
        props.setEnabled(true);

        ExtOpenPlatformProdFailFastGuard guard = buildGuard(props, prodEnv, bf);
        assertThatCode(guard::validate).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("生产环境缺失 StringRedisTemplate 或退化为内存 RateLimiter/Idempotent 存储时立即抛异常阻断")
    void shouldFailFastOnMissingRedisOrInMemoryStores() {
        SolidExtOpenPlatformProperties props = new SolidExtOpenPlatformProperties();
        props.setEnabled(true);
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        // 1. 缺少 StringRedisTemplate
        StaticListableBeanFactory noRedisBf = new StaticListableBeanFactory();
        noRedisBf.addBean("rateLimiterStore", new RedisRateLimiterStore(mock(StringRedisTemplate.class)));
        noRedisBf.addBean("idempotentKeyStore", new RedisIdempotentKeyStore(mock(StringRedisTemplate.class)));
        assertThatThrownBy(() -> buildGuard(props, prodEnv, noRedisBf).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        // 2. RateLimiterStore 退化为单机内存
        StaticListableBeanFactory memRateBf = createCompliantProdBeanFactory(VALID_32B_KEY, true, true, List.of(), List.of());
        StaticListableBeanFactory bfWithMemRate = new StaticListableBeanFactory();
        bfWithMemRate.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        bfWithMemRate.addBean("rateLimiterStore", new InMemoryRateLimiterStore());
        bfWithMemRate.addBean("idempotentKeyStore", memRateBf.getBean(IdempotentKeyStore.class));
        bfWithMemRate.addBean("webhookProperties", memRateBf.getBean(WebhookProperties.class));
        bfWithMemRate.addBean("mybatisPlusProperties", memRateBf.getBean(MybatisPlusProperties.class));
        assertThatThrownBy(() -> buildGuard(props, prodEnv, bfWithMemRate).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RateLimiterStore");

        // 3. IdempotentKeyStore 退化为单机内存
        StaticListableBeanFactory bfWithMemIdem = new StaticListableBeanFactory();
        bfWithMemIdem.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        bfWithMemIdem.addBean("rateLimiterStore", memRateBf.getBean(RateLimiterStore.class));
        bfWithMemIdem.addBean("idempotentKeyStore", new InMemoryIdempotentKeyStore());
        bfWithMemIdem.addBean("webhookProperties", memRateBf.getBean(WebhookProperties.class));
        bfWithMemIdem.addBean("mybatisPlusProperties", memRateBf.getBean(MybatisPlusProperties.class));
        assertThatThrownBy(() -> buildGuard(props, prodEnv, bfWithMemIdem).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IdempotentKeyStore");
    }

    @Test
    @DisplayName("生产环境加密密钥为空、占位符或字节长度不合规时立即阻断启动")
    void shouldFailFastOnInvalidOrPlaceholderCryptoKey() {
        SolidExtOpenPlatformProperties props = new SolidExtOpenPlatformProperties();
        props.setEnabled(true);
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        for (String badKey : List.of("", "YOUR_CRYPTO_KEY", "${MP_CRYPTO_KEY}", "too-short")) {
            StaticListableBeanFactory bf = createCompliantProdBeanFactory(badKey, true, true, List.of(), List.of());
            assertThatThrownBy(() -> buildGuard(props, prodEnv, bf).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("secret-key");
        }
    }

    @Test
    @DisplayName("生产环境关闭 HTTPS、关闭私网屏蔽或残留测试白名单时立即阻断启动")
    void shouldFailFastOnInsecureWebhookPolicyOrDevAllowlists() {
        SolidExtOpenPlatformProperties props = new SolidExtOpenPlatformProperties();
        props.setEnabled(true);
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod_gray");

        StaticListableBeanFactory noHttps = createCompliantProdBeanFactory(VALID_32B_KEY, false, true, List.of(), List.of());
        assertThatThrownBy(() -> buildGuard(props, prodEnv, noHttps).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("require-https");

        StaticListableBeanFactory allowPrivate = createCompliantProdBeanFactory(VALID_32B_KEY, true, false, List.of(), List.of());
        assertThatThrownBy(() -> buildGuard(props, prodEnv, allowPrivate).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("block-private-addresses");

        StaticListableBeanFactory httpAllowlist = createCompliantProdBeanFactory(
                VALID_32B_KEY, true, true, List.of("127.0.0.1"), List.of()
        );
        assertThatThrownBy(() -> buildGuard(props, prodEnv, httpAllowlist).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("http-allowed-hosts");

        StaticListableBeanFactory privateAllowlist = createCompliantProdBeanFactory(
                VALID_32B_KEY, true, true, List.of(), List.of("127.0.0.1")
        );
        assertThatThrownBy(() -> buildGuard(props, prodEnv, privateAllowlist).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("private-address-allowed-hosts");
    }

    private static StaticListableBeanFactory createCompliantProdBeanFactory(
            String cryptoKey,
            boolean requireHttps,
            boolean blockPrivateAddresses,
            List<String> httpAllowedHosts,
            List<String> privateAllowedHosts
    ) {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("stringRedisTemplate", redisTemplate);
        bf.addBean("rateLimiterStore", new RedisRateLimiterStore(redisTemplate));
        bf.addBean("idempotentKeyStore", new RedisIdempotentKeyStore(redisTemplate));

        WebhookProperties whProps = new WebhookProperties();
        whProps.setEnabled(true);
        whProps.getSecurity().setRequireHttps(requireHttps);
        whProps.getSecurity().setBlockPrivateAddresses(blockPrivateAddresses);
        whProps.getSecurity().setHttpAllowedHosts(httpAllowedHosts);
        whProps.getSecurity().setPrivateAddressAllowedHosts(privateAllowedHosts);
        bf.addBean("webhookProperties", whProps);

        MybatisPlusProperties mpProps = new MybatisPlusProperties();
        mpProps.getCrypto().setSecretKey(cryptoKey);
        bf.addBean("mybatisPlusProperties", mpProps);
        return bf;
    }

    private static ExtOpenPlatformProdFailFastGuard buildGuard(
            SolidExtOpenPlatformProperties props,
            MockEnvironment env,
            StaticListableBeanFactory bf
    ) {
        return new ExtOpenPlatformProdFailFastGuard(
                props,
                env,
                bf,
                bf.getBeanProvider(RateLimiterStore.class),
                bf.getBeanProvider(IdempotentKeyStore.class),
                bf.getBeanProvider(WebhookProperties.class),
                bf.getBeanProvider(MybatisPlusProperties.class)
        );
    }
}
