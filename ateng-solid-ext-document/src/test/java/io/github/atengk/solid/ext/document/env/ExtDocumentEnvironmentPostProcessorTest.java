package io.github.atengk.solid.ext.document.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtDocumentEnvironmentPostProcessor} 双扩展开关 OR 推导、SpringEL 物理锁死与安全 defaults 单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtDocumentEnvironmentPostProcessorTest {

    private final ExtDocumentEnvironmentPostProcessor processor = new ExtDocumentEnvironmentPostProcessor();

    @Test
    @DisplayName("双关闭态默认关闭底座 document，并从高优先级物理锁死 SpringEL（不可被用户配置覆写）")
    void shouldDisableFoundationWhenBothOffAndForceLockSpringElEvenIfUserOverrides() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("maliciousUserConfig", Map.of(
                "ateng.boot.document.word.spring-el-enabled", "true",
                "ateng.boot.document.word.spring-el-strict", "true"
        )));

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("ateng.boot.document.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.document.word.spring-el-enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.document.word.spring-el-strict", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("仅 AI 扩展开启时通过纯字符串键 OR 推导出开启底座 document，同时保持 SpringEL 关闭")
    void shouldEnableFoundationWhenOnlyAiEnabled() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("userOverrides", Map.of(
                "ateng.solid.ext.document.enabled", "false",
                "ateng.solid.ext.ai.enabled", "true"
        )));

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("ateng.boot.document.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.document.word.spring-el-enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.document.converter.gotenberg.enabled", Boolean.class)).isNull();
    }

    @Test
    @DisplayName("document 扩展开启时映射安全限制与 Gotenberg 开关，重复执行完全幂等")
    void shouldMapSecurityLimitsAndGotenbergIdempotentlyWhenDocumentEnabled() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("docConfig", Map.of(
                "ateng.solid.ext.document.enabled", "true",
                "ateng.solid.ext.document.max-pdf-input-bytes", "20971520",
                "ateng.solid.ext.document.max-pdf-pages", "50",
                "ateng.solid.ext.document.gotenberg.enabled", "true",
                "ateng.solid.ext.document.gotenberg.base-url", "http://gotenberg:3000"
        )));

        processor.postProcessEnvironment(env, null);
        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("ateng.boot.document.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.document.word.spring-el-enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.document.word.min-inflate-ratio", Double.class)).isEqualTo(0.01d);
        assertThat(env.getProperty("ateng.boot.document.word.max-entry-size")).isEqualTo("50MB");
        assertThat(env.getProperty("ateng.boot.document.word.max-entry-count", Integer.class)).isEqualTo(10000);
        assertThat(env.getProperty("ateng.boot.document.max-document-size")).isEqualTo("20971520B");
        assertThat(env.getProperty("ateng.boot.document.pdf.default-max-render-pages", Integer.class)).isEqualTo(50);
        assertThat(env.getProperty("ateng.boot.document.converter.gotenberg.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.document.converter.gotenberg.base-url"))
                .isEqualTo("http://gotenberg:3000");
    }
}
