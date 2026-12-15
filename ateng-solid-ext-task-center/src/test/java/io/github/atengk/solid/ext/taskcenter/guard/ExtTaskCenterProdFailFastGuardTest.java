package io.github.atengk.solid.ext.taskcenter.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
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
import java.util.Iterator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtTaskCenterProdFailFastGuard} 生产环境 Fail-Fast 防呆守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtTaskCenterProdFailFastGuardTest {

    private static final String VALID_BASE64_32_KEY =
            Base64.getEncoder().encodeToString("AtengSolidTaskCenterProdKey32Byte".getBytes(StandardCharsets.UTF_8));

    @Test
    @DisplayName("prod 环境下 Redis 与加密密钥均合规或非 prod / 关闭态应当正常放行")
    void shouldPassWhenProdCompliantOrNonProdOrDisabled() {
        SolidExtTaskCenterProperties enabledProps = new SolidExtTaskCenterProperties();
        enabledProps.setEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        prodEnv.setActiveProfiles("prod");
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));

        ExtTaskCenterProdFailFastGuard prodGuard = new ExtTaskCenterProdFailFastGuard(
                enabledProps, prodEnv, beanFactory, emptyMpProvider()
        );
        assertThatCode(prodGuard::afterSingletonsInstantiated).doesNotThrowAnyException();

        // dev 环境跳过严格核检
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        ExtTaskCenterProdFailFastGuard devGuard = new ExtTaskCenterProdFailFastGuard(
                enabledProps, devEnv, new StaticListableBeanFactory(), emptyMpProvider()
        );
        assertThatCode(devGuard::afterSingletonsInstantiated).doesNotThrowAnyException();

        // 关闭态在 prod 环境也跳过核检
        SolidExtTaskCenterProperties disabledProps = new SolidExtTaskCenterProperties();
        disabledProps.setEnabled(false);
        ExtTaskCenterProdFailFastGuard disabledGuard = new ExtTaskCenterProdFailFastGuard(
                disabledProps, prodEnv, new StaticListableBeanFactory(), emptyMpProvider()
        );
        assertThatCode(disabledGuard::afterSingletonsInstantiated).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("prod 环境启用扩展但缺少 StringRedisTemplate 时 Fail-Fast 阻断启动")
    void shouldFailWhenRedisMissingInProd() {
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        props.setEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_BASE64_32_KEY);
        prodEnv.setActiveProfiles("production");

        ExtTaskCenterProdFailFastGuard guard = new ExtTaskCenterProdFailFastGuard(
                props, prodEnv, new StaticListableBeanFactory(), emptyMpProvider()
        );
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "${SOLID_CRYPTO_KEY}", "YOUR_SECRET_KEY", "CHANGE_ME_123456", "too-short"})
    @DisplayName("prod 环境加密主密钥为空、含占位符或长度非法时直接阻断启动")
    void shouldFailWhenCryptoSecretKeyInvalidInProd(String badKey) {
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        props.setEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment()
                .withProperty("ateng.boot.mybatis-plus.crypto.secret-key", badKey);
        prodEnv.setActiveProfiles("prod-eu");

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));

        ExtTaskCenterProdFailFastGuard guard = new ExtTaskCenterProdFailFastGuard(
                props, prodEnv, beanFactory, emptyMpProvider()
        );
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ateng.boot.mybatis-plus.crypto.secret-key");
    }

    private static ObjectProvider<MybatisPlusProperties> emptyMpProvider() {
        return new ObjectProvider<>() {
            @Override
            public MybatisPlusProperties getObject() {
                return null;
            }

            @Override
            public MybatisPlusProperties getObject(Object... args) {
                return null;
            }

            @Override
            public MybatisPlusProperties getIfAvailable() {
                return null;
            }

            @Override
            public MybatisPlusProperties getIfUnique() {
                return null;
            }

            @Override
            public Iterator<MybatisPlusProperties> iterator() {
                return Stream.<MybatisPlusProperties>empty().iterator();
            }
        };
    }
}
