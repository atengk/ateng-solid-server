package io.github.atengk.solid.common.spi.open;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import io.github.atengk.solid.common.autoconfigure.OpenPlatformCommonAutoConfiguration;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-common} 开放平台 SPI 与默认 {@code Noop} 降级装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class OpenPlatformCommonSpiTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(OpenPlatformCommonAutoConfiguration.class));

    @AfterEach
    void tearDown() {
        OpenAppContextHolder.clear();
    }

    @Test
    @DisplayName("OpenAppPrincipal 应当防御性复制并锁定 scopes 集合，OpenAppContextHolder 支持绑定与清理")
    void shouldIsolatePrincipalScopesAndManageContextHolder() {
        Set<String> mutableScopes = new HashSet<>();
        mutableScopes.add("open:ping:read");
        OpenAppPrincipal principal = new OpenAppPrincipal(101L, "ak_demo_123", "演示应用", 10L, mutableScopes);

        mutableScopes.add("open:tamper");
        assertThat(principal.scopes()).containsExactly("open:ping:read");
        assertThatThrownBy(() -> principal.scopes().add("open:extra"))
                .isInstanceOf(UnsupportedOperationException.class);

        OpenAppPrincipal emptyScopesPrincipal = new OpenAppPrincipal(102L, "ak_empty", "空权限应用", 0L, null);
        assertThat(emptyScopesPrincipal.scopes()).isEmpty();

        assertThat(OpenAppContextHolder.get()).isNull();
        assertThat(OpenAppContextHolder.getOptional()).isEmpty();

        OpenAppContextHolder.set(principal);
        assertThat(OpenAppContextHolder.get()).isSameAs(principal);
        assertThat(OpenAppContextHolder.getOptional()).contains(principal);

        OpenAppContextHolder.set(null);
        assertThat(OpenAppContextHolder.get()).isNull();

        OpenAppContextHolder.set(principal);
        OpenAppContextHolder.clear();
        assertThat(OpenAppContextHolder.getOptional()).isEmpty();
    }

    @Test
    @DisplayName("未注册自定义实现时默认装配 NoopOpenWebhookEventPublisher，存在实现时自动让位")
    void shouldProvideNoopPublisherByDefaultAndYieldToCustomImplementation() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(OpenWebhookEventPublisher.class);
            OpenWebhookEventPublisher publisher = context.getBean(OpenWebhookEventPublisher.class);
            assertThat(publisher).isInstanceOf(NoopOpenWebhookEventPublisher.class);
            assertThatCode(() -> publisher.publish(0L, "open.ping.test", java.util.Map.of("ok", true)))
                    .doesNotThrowAnyException();
            assertThatCode(() -> publisher.publish(0L, "evt_1", "open.ping.test", null))
                    .doesNotThrowAnyException();
        });

        contextRunner
                .withBean("customPublisher", OpenWebhookEventPublisher.class, () -> new OpenWebhookEventPublisher() {
                    @Override
                    public void publish(Long tenantId, String eventType, Object data) {
                    }

                    @Override
                    public void publish(Long tenantId, String eventId, String eventType, Object data) {
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(OpenWebhookEventPublisher.class);
                    assertThat(context.getBean(OpenWebhookEventPublisher.class))
                            .isNotInstanceOf(NoopOpenWebhookEventPublisher.class);
                });
    }
}
