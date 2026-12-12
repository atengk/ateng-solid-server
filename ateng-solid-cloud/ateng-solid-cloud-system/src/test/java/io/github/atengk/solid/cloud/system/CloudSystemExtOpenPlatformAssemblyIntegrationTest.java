package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-open-platform} 扩展多环境配置围栏的声明一致性，
 * 以及在默认关闭态（{@code enabled=false}）下完全零装配、零过滤链、零独立表与零菜单种子。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class CloudSystemExtOpenPlatformAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-open-platform 围栏占位符与四项敏感脱敏参数")
    void shouldDeclareExtOpenPlatformPlaceholdersAndMaskParams() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.open-platform.enabled"))
                .isEqualTo("${SOLID_EXT_OPEN_PLATFORM_ENABLED:false}");
        assertThat(base.getProperty("ateng.boot.webhook.enabled"))
                .isEqualTo("${SOLID_EXT_OPEN_PLATFORM_ENABLED:${ateng.solid.ext.open-platform.enabled:false}}");
        assertThat(base.getProperty("ateng.solid.ext.open-platform.default-rate-limit-per-minute"))
                .isEqualTo("${SOLID_EXT_OPEN_PLATFORM_DEFAULT_RL_PER_MIN:600}");
        assertThat(base.getProperty("ateng.solid.ext.open-platform.log-retention-days"))
                .isEqualTo("${SOLID_EXT_OPEN_PLATFORM_LOG_RETENTION_DAYS:30}");
        List<String> excludeParams = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            Object val = base.getProperty("ateng.boot.web.operate-log.default-exclude-params[" + i + "]");
            if (val == null) {
                break;
            }
            excludeParams.add(val.toString());
        }
        assertThat(excludeParams)
                .contains("appSecret", "secondarySecret", "webhookSecret", "secondaryWebhookSecret");

        PropertySource<?> prod = loadSingleYaml(loader, "prod", "application-prod.yml");
        assertThat(prod.getProperty("ateng.boot.webhook.security.require-https")).isEqualTo(true);
        assertThat(prod.getProperty("ateng.boot.webhook.security.block-private-addresses")).isEqualTo(true);
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-open-platform 时应当保持零装配、零建表与零菜单种子")
    void shouldStayCompletelyAbsentInCloudSystemWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_open_platform_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidCloudSystemApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.ext.open-platform.enabled=false"
                )) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("open-platform");

            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extOpenPlatformFlywayRegistration");
            assertThat(ctx.containsBean("openPlatformAuthFilterRegistration")).isFalse();
            assertThat(ctx.containsBean("openAppController")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_open_app', 'ext_open_webhook', 'ext_open_call_log', 'ext_open_webhook_log', "
                            + "'flyway_schema_history_ext_open_platform')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 55000 AND 55007",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(seedMenuCount).isZero();
        }
    }

    private static PropertySource<?> loadSingleYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }
}
