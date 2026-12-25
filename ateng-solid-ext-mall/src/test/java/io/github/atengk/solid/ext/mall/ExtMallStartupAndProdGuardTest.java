package io.github.atengk.solid.ext.mall;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.mall.guard.ExtMallStartupAndProdGuard;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ExtMallStartupAndProdGuard} 全环境前置 {@code ext-member} 与生产环境四项硬熔断单元测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class ExtMallStartupAndProdGuardTest {

    private static final String VALID_32B_KEY = "12345678901234567890123456789012";

    @Test
    @DisplayName("扩展关闭态应直接跳过全部校验")
    void shouldSkipWhenDisabled() {
        SolidExtMallProperties props = new SolidExtMallProperties();
        props.setEnabled(false);
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThatCode(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, new DefaultListableBeanFactory(),
                emptyMemberServiceProvider(), emptyDescriptorProvider(), emptyMpPropsProvider()
        ).validate()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("全环境启用 ext-mall 时缺失 ext-member 开关、RemoteMemberService 或描述符均须阻断启动")
    void shouldFailFastWhenMemberPrerequisiteMissing() {
        SolidExtMallProperties props = new SolidExtMallProperties();
        props.setEnabled(true);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, devEnv, new DefaultListableBeanFactory(),
                memberServiceProvider(mock(RemoteMemberService.class)),
                memberDescriptorProvider("member"),
                emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        devEnv.setProperty("ateng.solid.ext.member.enabled", "true");
        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, devEnv, new DefaultListableBeanFactory(),
                emptyMemberServiceProvider(),
                memberDescriptorProvider("member"),
                emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, devEnv, new DefaultListableBeanFactory(),
                memberServiceProvider(mock(RemoteMemberService.class)),
                emptyDescriptorProvider(),
                emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        assertThatCode(() -> new ExtMallStartupAndProdGuard(
                props, devEnv, new DefaultListableBeanFactory(),
                memberServiceProvider(mock(RemoteMemberService.class)),
                memberDescriptorProvider("member"),
                emptyMpPropsProvider()
        ).validate()).doesNotThrowAnyException();

        props.setOrderExpireSecondsOverride(25);
        assertThatCode(() -> new ExtMallStartupAndProdGuard(
                props, devEnv, new DefaultListableBeanFactory(),
                memberServiceProvider(mock(RemoteMemberService.class)),
                memberDescriptorProvider("member"),
                emptyMpPropsProvider()
        ).validate()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("生产环境启用 ext-mall 须强校加密主密钥合法、模拟支付双锁死、禁用秒级超时覆写与 StringRedisTemplate 可用")
    void shouldEnforceProdCircuitBreakers() {
        SolidExtMallProperties props = new SolidExtMallProperties();
        props.setEnabled(true);
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        prodEnv.setProperty("ateng.solid.ext.member.enabled", "true");

        DefaultListableBeanFactory factoryWithRedis = new DefaultListableBeanFactory();
        factoryWithRedis.registerSingleton("stringRedisTemplate", mock(StringRedisTemplate.class));
        ObjectProvider<RemoteMemberService> memberSvc = memberServiceProvider(mock(RemoteMemberService.class));
        ObjectProvider<SolidExtensionDescriptor> memberDesc = memberDescriptorProvider("member");

        // 缺失加密主密钥
        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, factoryWithRedis, memberSvc, memberDesc, emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        // 占位符密钥
        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", "YOUR_CRYPTO_SECRET_KEY");
        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, factoryWithRedis, memberSvc, memberDesc, emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        // 非法长度密钥
        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", "short-key");
        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, factoryWithRedis, memberSvc, memberDesc, emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        // 合法密钥但开启 mock-pay-enabled
        prodEnv.setProperty("ateng.boot.mybatis-plus.crypto.secret-key", VALID_32B_KEY);
        props.setMockPayEnabled(true);
        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, factoryWithRedis, memberSvc, memberDesc, emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        // 合法密钥但开启 allow-mock-in-prod
        props.setMockPayEnabled(false);
        props.setAllowMockInProd(true);
        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, factoryWithRedis, memberSvc, memberDesc, emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        // 双锁死但启用秒级超时覆写
        props.setAllowMockInProd(false);
        props.setOrderExpireSecondsOverride(25);
        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, factoryWithRedis, memberSvc, memberDesc, emptyMpPropsProvider()
        ).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("order-expire-seconds-override");

        // 恢复默认关闭但缺失 StringRedisTemplate
        props.setOrderExpireSecondsOverride(0);
        assertThatThrownBy(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, new DefaultListableBeanFactory(), memberSvc, memberDesc, emptyMpPropsProvider()
        ).validate()).isInstanceOf(IllegalStateException.class);

        // 全部满足后通过
        assertThatCode(() -> new ExtMallStartupAndProdGuard(
                props, prodEnv, factoryWithRedis, memberSvc, memberDesc, emptyMpPropsProvider()
        ).validate()).doesNotThrowAnyException();
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<RemoteMemberService> emptyMemberServiceProvider() {
        ObjectProvider<RemoteMemberService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<RemoteMemberService> memberServiceProvider(RemoteMemberService service) {
        ObjectProvider<RemoteMemberService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(service);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<SolidExtensionDescriptor> emptyDescriptorProvider() {
        ObjectProvider<SolidExtensionDescriptor> provider = mock(ObjectProvider.class);
        when(provider.stream()).thenAnswer(inv -> Stream.empty());
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<SolidExtensionDescriptor> memberDescriptorProvider(String id) {
        SolidExtensionDescriptor descriptor = mock(SolidExtensionDescriptor.class);
        when(descriptor.getExtensionId()).thenReturn(id);
        ObjectProvider<SolidExtensionDescriptor> provider = mock(ObjectProvider.class);
        when(provider.stream()).thenAnswer(inv -> Stream.of(descriptor));
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MybatisPlusProperties> emptyMpPropsProvider() {
        ObjectProvider<MybatisPlusProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }
}
