package io.github.atengk.solid.ext.member.storage;

import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.autoconfigure.ExtMemberStorageAutoConfiguration;
import io.github.atengk.solid.ext.member.storage.autoconfigure.ExtMemberStorageReadOnlyOtpAutoConfiguration;
import io.github.atengk.solid.ext.member.storage.support.RedisReadOnlyMemberSmsOtpStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtMemberStorageReadOnlyOtpAutoConfiguration} 自动装配隔离与条件注册单元测试。
 *
 * @author Ateng
 * @since 2026-12-26
 */
class ExtMemberStorageReadOnlyOtpAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ExtMemberStorageReadOnlyOtpAutoConfiguration.class));

    @Test
    @DisplayName("开启态且存在 StringRedisTemplate 时应注册 RedisReadOnlyMemberSmsOtpStore")
    void shouldRegisterReadOnlyStoreWhenEnabledAndRedisPresent() {
        contextRunner
                .withPropertyValues("ateng.solid.ext.member.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(MemberSmsOtpStore.class);
                    assertThat(context.getBean(MemberSmsOtpStore.class))
                            .isInstanceOf(RedisReadOnlyMemberSmsOtpStore.class);
                });
    }

    @Test
    @DisplayName("开启态但无 StringRedisTemplate 时不应注册 MemberSmsOtpStore")
    void shouldSkipWhenRedisAbsent() {
        contextRunner
                .withPropertyValues("ateng.solid.ext.member.enabled=true")
                .run(context -> assertThat(context).doesNotHaveBean(MemberSmsOtpStore.class));
    }

    @Test
    @DisplayName("关闭态即使存在 StringRedisTemplate 也不应注册 MemberSmsOtpStore")
    void shouldSkipWhenDisabled() {
        contextRunner
                .withPropertyValues("ateng.solid.ext.member.enabled=false")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> assertThat(context).doesNotHaveBean(MemberSmsOtpStore.class));
    }

    @Test
    @DisplayName("ExtMemberStorageAutoConfiguration 不得包含嵌套 @Configuration 且独立自动配置必须写入 imports")
    void shouldPreventNestedConfigurationEarlyScanRegression() throws Exception {
        boolean hasNestedConfig = Arrays.stream(ExtMemberStorageAutoConfiguration.class.getDeclaredClasses())
                .anyMatch(cls -> cls.isAnnotationPresent(Configuration.class));
        assertThat(hasNestedConfig).isFalse();

        String resourcePath = "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports";
        try (InputStream is = ExtMemberStorageAutoConfiguration.class.getClassLoader().getResourceAsStream(resourcePath)) {
            assertThat(is).isNotNull();
            String importsContent = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(importsContent).contains(ExtMemberStorageReadOnlyOtpAutoConfiguration.class.getName());
        }
    }
}
