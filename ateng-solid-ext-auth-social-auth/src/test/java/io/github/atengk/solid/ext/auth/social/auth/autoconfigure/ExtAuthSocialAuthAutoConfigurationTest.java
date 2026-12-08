package io.github.atengk.solid.ext.auth.social.auth.autoconfigure;

import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.social.auth.service.ExtAuthSocialService;
import io.github.atengk.solid.ext.auth.social.auth.store.InMemorySocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.store.RedisSocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialTicketStore;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtAuthSocialAuthAutoConfiguration} 条件装配、零密钥登录前描述符排序与 Redis 延迟探测回归测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class ExtAuthSocialAuthAutoConfigurationTest {

    private final ApplicationContextRunner baseRunner = new ApplicationContextRunner()
            .withUserConfiguration(RequiredKernelMocksConfig.class)
            .withPropertyValues("ateng.solid.ext.auth-social.enabled=true");

    @Test
    @DisplayName("默认关闭态应当零装配且无启用渠道时不注册 auth-social 描述符")
    void shouldBackOffWhenDisabledOrNoEnabledProviders() {
        new ApplicationContextRunner()
                .withUserConfiguration(RequiredKernelMocksConfig.class)
                .withConfiguration(AutoConfigurations.of(ExtAuthSocialAuthAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).doesNotHaveBean(ExtAuthSocialService.class);
                    assertThat(context).doesNotHaveBean(SocialTicketStore.class);
                    assertThat(context).doesNotHaveBean(SolidExtensionDescriptor.class);
                });

        baseRunner
                .withConfiguration(AutoConfigurations.of(ExtAuthSocialAuthAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(ExtAuthSocialService.class);
                    assertThat(context).hasSingleBean(SocialTicketStore.class);
                    assertThat(context.getBean(SocialTicketStore.class)).isInstanceOf(InMemorySocialTicketStore.class);
                    assertThat(context).doesNotHaveBean(SolidExtensionDescriptor.class);
                });
    }

    @Test
    @DisplayName("延迟注入 StringRedisTemplate 仍应激活 RedisSocialTicketStore 且按 sort/providerKey 排序输出零密钥元数据")
    @SuppressWarnings("unchecked")
    void shouldActivateRedisStoreAndExposeSortedSecretFreeDescriptor() {
        baseRunner
                .withUserConfiguration(ExtAuthSocialAuthAutoConfiguration.class)
                .withConfiguration(AutoConfigurations.of(DelayedRedisAutoConfig.class))
                .withPropertyValues(
                        "ateng.solid.ext.auth-social.providers.github.enabled=true",
                        "ateng.solid.ext.auth-social.providers.github.provider=GITHUB",
                        "ateng.solid.ext.auth-social.providers.github.display-name=GitHub",
                        "ateng.solid.ext.auth-social.providers.github.sort=20",
                        "ateng.solid.ext.auth-social.providers.github.client-id=cid-gh",
                        "ateng.solid.ext.auth-social.providers.github.client-secret=sec-gh",
                        "ateng.solid.ext.auth-social.providers.wecom-main.enabled=true",
                        "ateng.solid.ext.auth-social.providers.wecom-main.provider=WECOM",
                        "ateng.solid.ext.auth-social.providers.wecom-main.display-name=企业微信",
                        "ateng.solid.ext.auth-social.providers.wecom-main.sort=10",
                        "ateng.solid.ext.auth-social.providers.wecom-main.client-id=cid-wc",
                        "ateng.solid.ext.auth-social.providers.wecom-main.client-secret=sec-wc"
                )
                .run(context -> {
                    assertThat(context.getBean(SocialTicketStore.class)).isInstanceOf(RedisSocialTicketStore.class);
                    assertThat(context).hasSingleBean(SolidExtensionDescriptor.class);
                    SolidExtensionDescriptor descriptor = context.getBean(SolidExtensionDescriptor.class);
                    assertThat(descriptor.getExtensionId()).isEqualTo("auth-social");
                    assertThat(descriptor.exposeBeforeLogin()).isTrue();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isFalse();

                    List<Map<String, Object>> providers =
                            (List<Map<String, Object>>) descriptor.getBeforeLoginMetadata().get("providers");
                    assertThat(providers).hasSize(2);
                    assertThat(providers.get(0)).containsEntry("providerKey", "wecom-main");
                    assertThat(providers.get(1)).containsEntry("providerKey", "github");
                    assertThat(providers.get(0)).doesNotContainKeys("clientId", "clientSecret", "issuerUri", "tokenUri");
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
