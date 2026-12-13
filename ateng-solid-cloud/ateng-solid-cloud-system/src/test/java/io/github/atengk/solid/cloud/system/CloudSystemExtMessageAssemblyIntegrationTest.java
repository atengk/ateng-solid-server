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
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-message} 扩展多环境配置围栏的声明一致性，
 * 以及在默认关闭态（{@code enabled=false}）下完全零装配、零控制器、零独立表与零菜单种子。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class CloudSystemExtMessageAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-message 围栏占位符与 prod 非生产 Webhook 豁免禁令")
    void shouldDeclareExtMessagePlaceholdersAndProdSecurityBaseline() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.message.enabled"))
                .isEqualTo("${SOLID_EXT_MESSAGE_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.message.allow-platform-fallback"))
                .isEqualTo("${SOLID_EXT_MESSAGE_ALLOW_PLATFORM_FALLBACK:false}");
        assertThat(base.getProperty("ateng.solid.ext.message.max-receivers-per-batch"))
                .isEqualTo(100);
        assertThat(base.getProperty("ateng.solid.ext.message.allow-private-webhook-in-non-prod"))
                .isEqualTo(false);

        PropertySource<?> prod = loadSingleYaml(loader, "prod", "application-prod.yml");
        assertThat(prod.getProperty("ateng.solid.ext.message.allow-private-webhook-in-non-prod"))
                .isEqualTo(false);
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-message 时应当保持零装配、零建表与零菜单种子")
    void shouldStayCompletelyAbsentInCloudSystemWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_message_off_" + System.nanoTime()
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
                        "--ateng.solid.ext.message.enabled=false"
                )) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("message");

            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extMessageFlywayRegistration");
            assertThat(ctx.containsBean("messageChannelController")).isFalse();
            assertThat(ctx.containsBean("messageTemplateController")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_message_channel', 'ext_message_template', 'ext_message_log', "
                            + "'flyway_schema_history_ext_message')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 57000 AND 57005",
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
