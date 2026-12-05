package io.github.atengk.solid.cloud.system;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-cloud-system} 对 {@code ext-notice} 扩展开关与 {@code ateng.boot.realtime.*}
 * 安全基线占位符装配契约测试（随扩展裁剪同步剥离）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class CloudSystemExtNoticeAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳基础 YAML 应当声明 ext-notice 开关与 SSE 独占锁定占位符")
    void shouldDeclareExtNoticeAndRealtimeBaselineInCloudSystemYaml() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load("base", new ClassPathResource("application.yml"));
        assertThat(sources).hasSize(1);
        PropertySource<?> base = sources.getFirst();
        assertThat(base.getProperty("ateng.solid.ext.notice.enabled"))
                .isEqualTo("${SOLID_EXT_NOTICE_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.notice.realtime-enabled"))
                .isEqualTo("${SOLID_EXT_NOTICE_REALTIME_ENABLED:false}");
        assertThat(base.getProperty("ateng.boot.realtime.enabled"))
                .isEqualTo("${SOLID_EXT_NOTICE_REALTIME_ENABLED:false}");
        assertThat(base.getProperty("ateng.boot.realtime.websocket.enabled")).isEqualTo(false);
        assertThat(base.getProperty("ateng.boot.realtime.sse.path")).isEqualTo("/admin/ext/notice/stream");
        assertThat(base.getProperty("ateng.boot.realtime.auth.login-type")).isEqualTo("admin");
        assertThat(base.getProperty("ateng.boot.realtime.auth.token-name")).isEqualTo("satoken-admin");
        assertThat(base.getProperty("ateng.boot.realtime.heartbeat.interval")).isEqualTo("25s");
        assertThat(base.getProperty("ateng.boot.realtime.heartbeat.idle-timeout")).isNull();
    }
}
