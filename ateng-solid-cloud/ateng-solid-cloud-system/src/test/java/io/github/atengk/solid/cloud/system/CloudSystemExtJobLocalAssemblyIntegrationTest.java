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
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-job-local} 扩展多环境配置围栏的声明一致性，
 * 以及在默认关闭态（{@code enabled=false}）下完全零装配、零线程池、零独立表与零菜单种子。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class CloudSystemExtJobLocalAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳四档 YAML 应当声明 ext-job-local 围栏占位符并保持 demo-handler 差异化默认策略")
    void shouldDeclareExtJobLocalPlaceholdersAndProfileDifferentiation() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");
        assertThat(base.getProperty("ateng.solid.ext.job-local.enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.job-local.log-retention-days"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_LOG_RETENTION_DAYS:30}");
        assertThat(base.getProperty("ateng.solid.ext.job-local.demo-handler-enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_DEMO_HANDLER_ENABLED:false}");
        assertThat(base.getProperty("ateng.boot.job.local.cluster-sync.enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_CLUSTER_SYNC_ENABLED:true}");

        PropertySource<?> dev = loadSingleYaml(loader, "dev", "application-dev.yml");
        assertThat(dev.getProperty("ateng.solid.ext.job-local.demo-handler-enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_DEMO_HANDLER_ENABLED:true}");

        PropertySource<?> testYaml = loadSingleYaml(loader, "test", "application-test.yml");
        assertThat(testYaml.getProperty("ateng.solid.ext.job-local.demo-handler-enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_DEMO_HANDLER_ENABLED:true}");

        PropertySource<?> prod = loadSingleYaml(loader, "prod", "application-prod.yml");
        assertThat(prod.getProperty("ateng.solid.ext.job-local.demo-handler-enabled"))
                .isEqualTo("${SOLID_EXT_JOB_LOCAL_DEMO_HANDLER_ENABLED:false}");
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-job-local 时应当保持零装配、零线程池、零建表与零菜单种子")
    void shouldStayCompletelyAbsentInCloudSystemWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_job_local_off_" + System.nanoTime()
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
                        "--ateng.solid.ext.job-local.enabled=false"
                )) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("job-local");

            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extJobLocalFlywayRegistration");
            assertThat(ctx.containsBean("extJobLocalController")).isFalse();
            assertThat(ctx.containsBean("localJobTaskScheduler")).isFalse();
            assertThat(ctx.containsBean("localJobWorkerExecutor")).isFalse();
            assertThat(ctx.containsBean("extJobLocalTriggerExecutor")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_job', 'ext_job_log', 'flyway_schema_history_ext_job_local')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 53000 AND 53006",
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
