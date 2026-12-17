package io.github.atengk.solid.ext.pay.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtPayEnvironmentPostProcessor} 单开关联动与底座安全默认值单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtPayEnvironmentPostProcessorTest {

    private final ExtPayEnvironmentPostProcessor processor = new ExtPayEnvironmentPostProcessor();

    @Test
    @DisplayName("默认关闭态联动关闭 ateng.boot.pay 并硬关闭回调、转账、分账与默认商户回退")
    void shouldDisableFoundationPayAndUnsafeFeaturesByDefault() {
        MockEnvironment env = new MockEnvironment();
        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("ateng.boot.pay.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.callback.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.callback.allow-default-route", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.transfer.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.profit-sharing.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.registry.fallback-to-default", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("开启态联动启用底座并默认开启微信/支付宝模板，同时保持内置危险开关关闭且允许用户显式覆写")
    void shouldEnableFoundationTemplatesOnSwitchAndRespectExplicitOverrides() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("userOverrides", Map.of(
                "ateng.solid.ext.pay.enabled", "true",
                "ateng.boot.pay.alipay.enabled", "false"
        )));

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("ateng.boot.pay.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.pay.wechat.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.pay.alipay.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.callback.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.transfer.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.profit-sharing.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.pay.registry.fallback-to-default", Boolean.class)).isFalse();
    }
}
