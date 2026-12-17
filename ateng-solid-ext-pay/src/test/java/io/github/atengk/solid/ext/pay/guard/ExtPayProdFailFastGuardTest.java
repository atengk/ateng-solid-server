package io.github.atengk.solid.ext.pay.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtPayProdFailFastGuard} 生产环境四项硬守卫 Fail-Fast 单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtPayProdFailFastGuardTest {

    private static final String VALID_BASE64_32_KEY =
            Base64.getEncoder().encodeToString("AtengSolidPayAesKey2026ForProd32".getBytes(StandardCharsets.UTF_8));

    @Test
    @DisplayName("prod 全部合规放行；非 prod 或扩展关闭时跳过强校验")
    void shouldPassWhenProdCompliantOrNonProdOrDisabled() {
        SolidExtPayProperties prodProps = new SolidExtPayProperties();
        prodProps.setEnabled(true);
        prodProps.setAllowMockInProd(false);
        prodProps.setPublicNotifyBaseUrl("https://pay.example.com");

        MockEnvironment prodEnv = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        prodEnv.setActiveProfiles("prod-cn");

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));

        ExtPayProdFailFastGuard prodGuard = new ExtPayProdFailFastGuard(
                prodProps, prodEnv, beanFactory, emptyMpProvider());
        assertThatCode(prodGuard::afterSingletonsInstantiated).doesNotThrowAnyException();

        SolidExtPayProperties devProps = new SolidExtPayProperties();
        devProps.setEnabled(true);
        devProps.setAllowMockInProd(true);
        devProps.setPublicNotifyBaseUrl("http://localhost:28100");
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> new ExtPayProdFailFastGuard(
                devProps, devEnv, new StaticListableBeanFactory(), emptyMpProvider()).validate())
                .doesNotThrowAnyException();

        SolidExtPayProperties offProps = new SolidExtPayProperties();
        offProps.setEnabled(false);
        offProps.setAllowMockInProd(true);
        assertThatCode(() -> new ExtPayProdFailFastGuard(
                offProps, prodEnv, new StaticListableBeanFactory(), emptyMpProvider()).validate())
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "${MY_CRYPTO_KEY}", "YOUR_CRYPTO_SECRET_KEY", "CHANGE_ME_1234", "too-short"})
    @DisplayName("prod 主加密密钥缺失、含占位符或长度非法时直接阻断启动")
    void shouldFailOnInvalidCryptoKeyInProd(String invalidKey) {
        SolidExtPayProperties props = compliantProdProps();
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", invalidKey);
        env.setActiveProfiles("production");

        StaticListableBeanFactory beanFactory = redisBeanFactory();
        ExtPayProdFailFastGuard guard = new ExtPayProdFailFastGuard(props, env, beanFactory, emptyMpProvider());

        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ateng.boot.mybatis-plus.crypto.secret-key");
    }

    @Test
    @DisplayName("prod 缺失 StringRedisTemplate Bean 时直接阻断启动")
    void shouldFailWhenRedisMissingInProd() {
        SolidExtPayProperties props = compliantProdProps();
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        env.setActiveProfiles("prod");

        ExtPayProdFailFastGuard guard = new ExtPayProdFailFastGuard(
                props, env, new StaticListableBeanFactory(), emptyMpProvider());
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");
    }

    @Test
    @DisplayName("prod 开启 allow-mock-in-prod=true 时直接阻断启动")
    void shouldFailWhenAllowMockInProdEnabled() {
        SolidExtPayProperties props = compliantProdProps();
        props.setAllowMockInProd(true);
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        env.setActiveProfiles("prod");

        ExtPayProdFailFastGuard guard = new ExtPayProdFailFastGuard(
                props, env, redisBeanFactory(), emptyMpProvider());
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allow-mock-in-prod");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "http://pay.example.com",
            "https://localhost:8443",
            "https://127.0.0.1:8443",
            "https://[::1]:8443",
            "https://pay.example.com?a=1",
            "https://pay.example.com#frag",
            "YOUR_NOTIFY_BASE_URL",
            "${SOLID_EXT_PAY_PUBLIC_NOTIFY_BASE_URL}"
    })
    @DisplayName("prod 回调基址非 HTTPS、回环、带查询串/锚点或占位符时直接阻断启动")
    void shouldFailOnInvalidNotifyBaseUrlInProd(String invalidUrl) {
        SolidExtPayProperties props = compliantProdProps();
        props.setPublicNotifyBaseUrl(invalidUrl);
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        env.setActiveProfiles("prod");

        ExtPayProdFailFastGuard guard = new ExtPayProdFailFastGuard(
                props, env, redisBeanFactory(), emptyMpProvider());
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("public-notify-base-url");
    }

    private static SolidExtPayProperties compliantProdProps() {
        SolidExtPayProperties props = new SolidExtPayProperties();
        props.setEnabled(true);
        props.setAllowMockInProd(false);
        props.setPublicNotifyBaseUrl("https://pay.example.com");
        return props;
    }

    private static StaticListableBeanFactory redisBeanFactory() {
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        return bf;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MybatisPlusProperties> emptyMpProvider() {
        return mock(ObjectProvider.class);
    }
}
