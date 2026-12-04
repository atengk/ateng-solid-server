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
 * {@code ateng-solid-cloud-system} 对 {@code ext-file} 扩展配置占位符装配契约测试（随扩展裁剪同步剥离）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
class CloudSystemExtFileAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳基础 YAML 应当声明 ext-file 开关与公开访问基址环境变量占位符")
    void shouldDeclareExtFileConfigPlaceholdersInCloudSystemYaml() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load("base", new ClassPathResource("application.yml"));
        assertThat(sources).hasSize(1);
        PropertySource<?> base = sources.getFirst();
        assertThat(base.getProperty("ateng.solid.ext.file.enabled"))
                .isEqualTo("${SOLID_EXT_FILE_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.file.public-base-url"))
                .isEqualTo("${SOLID_EXT_FILE_PUBLIC_BASE_URL:}");
    }
}
