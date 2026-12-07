package io.github.atengk.solid.ext.auth.otp.autoconfigure;

import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.ext.auth.otp.store.InMemoryOtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.RedisOtpCodeStore;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtAuthOtpAutoConfiguration} 延迟探测 {@link StringRedisTemplate} 与存储装配顺序回归测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class ExtAuthOtpAutoConfigurationTest {

    private final ApplicationContextRunner baseRunner = new ApplicationContextRunner()
            .withUserConfiguration(RequiredKernelMocksConfig.class)
            .withPropertyValues("ateng.solid.ext.auth-otp.enabled=true");

    @Test
    @DisplayName("当 ExtAuthOtpAutoConfiguration 被 @ComponentScan 提前解析且 Redis 稍后自动装配时仍应激活 RedisOtpCodeStore")
    void shouldActivateRedisOtpStoreEvenWhenUserScannedBeforeRedisAutoConfiguration() {
        baseRunner
                .withUserConfiguration(ExtAuthOtpAutoConfiguration.class)
                .withConfiguration(AutoConfigurations.of(DelayedRedisAutoConfig.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(OtpCodeStore.class);
                    assertThat(context.getBean(OtpCodeStore.class)).isInstanceOf(RedisOtpCodeStore.class);
                });
    }

    @Test
    @DisplayName("当容器中不存在 StringRedisTemplate 时应当安全降级为 InMemoryOtpCodeStore")
    void shouldFallbackToInMemoryOtpStoreWhenStringRedisTemplateMissing() {
        baseRunner
                .withUserConfiguration(ExtAuthOtpAutoConfiguration.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(OtpCodeStore.class);
                    assertThat(context.getBean(OtpCodeStore.class)).isInstanceOf(InMemoryOtpCodeStore.class);
                });
    }

    @Test
    @DisplayName("当用户已自定义注册 OtpCodeStore Bean 时 @ConditionalOnMissingBean 应当正常退让")
    void shouldYieldToCustomOtpCodeStoreBean() {
        OtpCodeStore customStore = mock(OtpCodeStore.class);
        baseRunner
                .withBean("customOtpCodeStore", OtpCodeStore.class, () -> customStore)
                .withUserConfiguration(ExtAuthOtpAutoConfiguration.class)
                .withConfiguration(AutoConfigurations.of(DelayedRedisAutoConfig.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(OtpCodeStore.class);
                    assertThat(context.getBean(OtpCodeStore.class)).isSameAs(customStore);
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class RequiredKernelMocksConfig {

        @Bean
        AuthKernelSupport authKernelSupport() {
            return mock(AuthKernelSupport.class);
        }

        @Bean
        RemoteUserService remoteUserService() {
            return mock(RemoteUserService.class);
        }

        @Bean
        RemotePermissionService remotePermissionService() {
            return mock(RemotePermissionService.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class DelayedRedisAutoConfig {

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }
    }
}
