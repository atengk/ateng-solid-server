package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskSubmitter;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-task-center} 扩展默认关闭态零装配、
 * 环境变量占位符声明一致、零独立表及零菜单种子，以及不向 {@link TenantIgnoreTableProvider}
 * 注册受行级租户隔离的 {@code ext_async_task}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class CloudSystemExtTaskCenterAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-task-center 围栏占位符与核心默认参数")
    void shouldDeclareExtTaskCenterConfigurationFence() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.task-center.enabled"))
                .isEqualTo("${SOLID_EXT_TASK_CENTER_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.task-center.upload-mode"))
                .isEqualTo("${SOLID_EXT_TASK_CENTER_UPLOAD_MODE:AUTO}");
        assertThat(base.getProperty("ateng.solid.ext.task-center.max-concurrent-per-user"))
                .isEqualTo(3);
        assertThat(base.getProperty("ateng.solid.ext.task-center.max-concurrent-per-tenant"))
                .isEqualTo(10);
        assertThat(base.getProperty("ateng.solid.ext.task-center.cleanup-cron"))
                .isEqualTo("0 45 3 * * ?");
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-task-center 时应当保持零装配、零建表、零菜单且提交门面维持 Noop")
    void shouldStayCompletelyAbsentInCloudSystemWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_task_center_off_" + System.nanoTime()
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
                        "--ateng.solid.ext.task-center.enabled=false"
                )) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("task-center");

            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extTaskCenterFlywayRegistration");
            assertThat(ctx.containsBean("myTaskController")).isFalse();
            assertThat(ctx.containsBean("manageTaskController")).isFalse();
            assertThat(ctx.containsBean("asyncTaskExecutionEngine")).isFalse();
            assertThat(ctx.getBean(SolidAsyncTaskSubmitter.class).isAvailable()).isFalse();

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).doesNotContain("ext_async_task");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_async_task', 'flyway_schema_history_ext_task_center')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 58000 AND 58002",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(seedMenuCount).isZero();
        }
    }

    private static PropertySource<?> loadSingleYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> loaded = loader.load(name, new ClassPathResource(path));
        assertThat(loaded).hasSize(1);
        return loaded.getFirst();
    }
}
