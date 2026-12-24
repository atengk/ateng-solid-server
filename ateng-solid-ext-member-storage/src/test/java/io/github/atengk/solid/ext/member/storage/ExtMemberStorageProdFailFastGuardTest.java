package io.github.atengk.solid.ext.member.storage;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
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
 * {@link ExtMemberStorageProdFailFastGuard} 生产启动期加密主密钥与 Redis 熔断校验单元测试。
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
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThatCode(() -> new ExtMemberStorageProdFailFastGuard(
                disabledProps, prodEnv, new DefaultListableBeanFactory(), emptyProvider()).validate())
                .doesNotThrowAnyException();

        SolidExtMemberProperties enabledProps = new SolidExtMemberProperties();
        enabledProps.setEnabled(true);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, devEnv, new DefaultListableBeanFactory(), emptyProvider()).validate())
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
                enabledProps, prodEnv, factoryWithRedis, emptyProvider()).validate())
                .isInstanceOf(IllegalStateException.class);

        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", "YOUR_CRYPTO_SECRET_KEY");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, factoryWithRedis, emptyProvider()).validate())
                .isInstanceOf(IllegalStateException.class);

        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", "too-short");
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, factoryWithRedis, emptyProvider()).validate())
                .isInstanceOf(IllegalStateException.class);

        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_32B_KEY);
        assertThatThrownBy(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, new DefaultListableBeanFactory(), emptyProvider()).validate())
                .isInstanceOf(IllegalStateException.class);

        assertThatCode(() -> new ExtMemberStorageProdFailFastGuard(
                enabledProps, prodEnv, factoryWithRedis, emptyProvider()).validate())
                .doesNotThrowAnyException();
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MybatisPlusProperties> emptyProvider() {
        ObjectProvider<MybatisPlusProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }
}
