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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-screen} 扩展多环境配置围栏的声明一致性，
 * 以及在默认关闭态（{@code enabled=false}）下完全零装配、零控制器、零独立表与零菜单种子。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class CloudSystemExtScreenAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-screen 围栏占位符与 dev/prod 演示指标切换基线")
    void shouldDeclareExtScreenPlaceholdersAndEnvironmentToggles() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.screen.enabled"))
                .isEqualTo("${SOLID_EXT_SCREEN_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.screen.realtime-enabled"))
                .isEqualTo("${SOLID_EXT_SCREEN_REALTIME_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.screen.demo-metrics-enabled"))
                .isEqualTo("${SOLID_EXT_SCREEN_DEMO_METRICS_ENABLED:false}");
        assertThat(base.getProperty("ateng.boot.realtime.websocket.path"))
                .isEqualTo("/admin/ext/screen/ws");
        assertThat(base.getProperty("ateng.boot.realtime.websocket.max-text-message-buffer-size"))
                .isEqualTo("512KB");
        assertThat(base.getProperty("ateng.boot.realtime.websocket.overflow-policy"))
                .isEqualTo("DROP_OLDEST_DROPPABLE");

        PropertySource<?> dev = loadSingleYaml(loader, "dev", "application-dev.yml");
        assertThat(dev.getProperty("ateng.solid.ext.screen.demo-metrics-enabled"))
                .isEqualTo("${SOLID_EXT_SCREEN_DEMO_METRICS_ENABLED:true}");

        PropertySource<?> prod = loadSingleYaml(loader, "prod", "application-prod.yml");
        assertThat(prod.getProperty("ateng.solid.ext.screen.demo-metrics-enabled"))
                .isEqualTo("${SOLID_EXT_SCREEN_DEMO_METRICS_ENABLED:false}");
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-screen 时应当保持零装配、零建表与零菜单种子")
    void shouldStayCompletelyAbsentInCloudSystemWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_screen_off_" + System.nanoTime()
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
                        "--ateng.solid.ext.screen.enabled=false"
                )) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("screen");

            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extScreenFlywayRegistration");
            assertThat(ctx.containsBean("screenAdminController")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_screen', 'ext_screen_share', 'flyway_schema_history_ext_screen')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 56000 AND 56007",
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
