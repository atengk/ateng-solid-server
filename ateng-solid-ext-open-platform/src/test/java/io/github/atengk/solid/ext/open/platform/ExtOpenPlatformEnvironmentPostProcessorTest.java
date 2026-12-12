package io.github.atengk.solid.ext.open.platform;

import io.github.atengk.solid.ext.open.platform.env.ExtOpenPlatformEnvironmentPostProcessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtOpenPlatformEnvironmentPostProcessor} 单开关联动与优先级让位单元测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ExtOpenPlatformEnvironmentPostProcessorTest {

    private final ExtOpenPlatformEnvironmentPostProcessor processor = new ExtOpenPlatformEnvironmentPostProcessor();

    @Test
    @DisplayName("扩展开关关闭或未设置时不得向环境注入任何 ateng.boot.webhook 默认属性")
    void shouldInjectNothingWhenExtensionDisabledOrUnset() {
        MockEnvironment unsetEnv = new MockEnvironment();
        processor.postProcessEnvironment(unsetEnv, new SpringApplication(Object.class));
        assertThat(unsetEnv.getPropertySources().contains(
                ExtOpenPlatformEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME)).isFalse();
        assertThat(unsetEnv.getProperty("ateng.boot.webhook.enabled")).isNull();

        MockEnvironment disabledEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.open-platform.enabled", "false");
        processor.postProcessEnvironment(disabledEnv, new SpringApplication(Object.class));
        assertThat(disabledEnv.getPropertySources().contains(
                ExtOpenPlatformEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME)).isFalse();
        assertThat(disabledEnv.getProperty("ateng.boot.webhook.enabled")).isNull();
    }

    @Test
    @DisplayName("扩展开启时应以最低优先级 addLast 联动注入 webhook 默认参数且允许显式配置覆盖")
    void shouldInjectWebhookDefaultsAtLowestPriorityWhenEnabled() {
        MockEnvironment enabledEnv = new MockEnvironment();
        enabledEnv.getPropertySources().addFirst(new MapPropertySource("userOverride", Map.of(
                "ateng.solid.ext.open-platform.enabled", "true",
                "ateng.boot.webhook.security.max-response-bytes", "32KB"
        )));

        processor.postProcessEnvironment(enabledEnv, new SpringApplication(Object.class));

        assertThat(enabledEnv.getPropertySources().contains(
                ExtOpenPlatformEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME)).isTrue();
        assertThat(enabledEnv.getProperty("ateng.boot.webhook.enabled", Boolean.class)).isTrue();
        assertThat(enabledEnv.getProperty("ateng.boot.webhook.retry.max-attempts", Integer.class)).isEqualTo(6);
        assertThat(enabledEnv.getProperty("ateng.boot.webhook.retry.schedule[0]")).isEqualTo("10s");
        assertThat(enabledEnv.getProperty("ateng.boot.webhook.retry.schedule[4]")).isEqualTo("2h");
        // 用户显式覆盖优先于最低优先级 addLast 默认源
        assertThat(enabledEnv.getProperty("ateng.boot.webhook.security.max-response-bytes")).isEqualTo("32KB");
    }
}
