package io.github.atengk.solid.ext.message.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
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
 * {@link ExtMessageProdFailFastGuard} 生产环境 4 条安全底线 Fail-Fast 启动守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class ExtMessageProdFailFastGuardTest {

    private static final String VALID_BASE64_32_KEY =
            Base64.getEncoder().encodeToString("AtengSolidMsgAesKey2026ForProd32".getBytes(StandardCharsets.UTF_8));

    @Test
    @DisplayName("prod 环境下全安全基线合规正常放行；非 prod 环境跳过强拦截")
    void shouldPassWhenAllProdInvariantsHoldOrNonProdProfile() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setEnabled(true);
        props.setAllowPrivateWebhookInNonProd(false);

        MockEnvironment prodEnv = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        prodEnv.setActiveProfiles("prod-cn");

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));

        ExtMessageProdFailFastGuard prodGuard = new ExtMessageProdFailFastGuard(
                props, prodEnv, beanFactory, emptyMpProvider());
        assertThatCode(prodGuard::afterSingletonsInstantiated).doesNotThrowAnyException();

        // 非 prod 环境即便缺 Redis、缺密钥且开启私网放行亦自动通过
        SolidExtMessageProperties devProps = new SolidExtMessageProperties();
        devProps.setEnabled(true);
        devProps.setAllowPrivateWebhookInNonProd(true);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        ExtMessageProdFailFastGuard devGuard = new ExtMessageProdFailFastGuard(
                devProps, devEnv, new StaticListableBeanFactory(), emptyMpProvider());
        assertThatCode(devGuard::afterSingletonsInstantiated).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("prod 环境缺失 StringRedisTemplate 时 Fail-Fast 抛出 IllegalStateException")
    void shouldFailWhenStringRedisTemplateMissingInProd() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setEnabled(true);

        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        env.setActiveProfiles("prod");

        ExtMessageProdFailFastGuard guard = new ExtMessageProdFailFastGuard(
                props, env, new StaticListableBeanFactory(), emptyMpProvider());

        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "${MY_CRYPTO_KEY}", "YOUR_SECRET_KEY", "CHANGE_ME_123456", "shortKey"})
    @DisplayName("prod 环境字段加密主密钥缺失、含占位符或长度非法时直接阻断启动")
    void shouldFailWhenCryptoSecretKeyInvalidInProd(String invalidKey) {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setEnabled(true);

        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", invalidKey);
        env.setActiveProfiles("production");

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));

        ExtMessageProdFailFastGuard guard = new ExtMessageProdFailFastGuard(
                props, env, beanFactory, emptyMpProvider());

        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ateng.boot.mybatis-plus.crypto.secret-key");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ateng.boot.sms.sandbox.enabled",
            "ateng.boot.sms.sandbox.log-only",
            "ateng.boot.sms.allow-mock-in-prod",
            "ateng.boot.mail.sandbox.enabled",
            "ateng.boot.mail.sandbox.log-only"
    })
    @DisplayName("prod 环境任一短信/邮件沙箱或 Mock 开关为 true 时直接阻断启动")
    void shouldFailWhenAnySandboxOrMockFlagEnabledInProd(String flagKey) {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setEnabled(true);

        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY)
                .withProperty(flagKey, "true");
        env.setActiveProfiles("prod");

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));

        ExtMessageProdFailFastGuard guard = new ExtMessageProdFailFastGuard(
                props, env, beanFactory, emptyMpProvider());

        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(flagKey);
    }

    @Test
    @DisplayName("prod 环境开启 allow-private-webhook-in-non-prod=true 时直接阻断启动")
    void shouldFailWhenPrivateWebhookAllowedInProd() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setEnabled(true);
        props.setAllowPrivateWebhookInNonProd(true);

        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        env.setActiveProfiles("prod");

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));

        ExtMessageProdFailFastGuard guard = new ExtMessageProdFailFastGuard(
                props, env, beanFactory, emptyMpProvider());

        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allow-private-webhook-in-non-prod");
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MybatisPlusProperties> emptyMpProvider() {
        return mock(ObjectProvider.class);
    }
}
