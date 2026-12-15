package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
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
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-audit-diff} 扩展默认关闭态零装配、
 * 自动推导关闭 {@code ateng.boot.audit-diff.enabled=false}、环境变量占位符声明一致、零独立表及零菜单种子，
 * 以及绝不向 {@link TenantIgnoreTableProvider} 注册受行级租户隔离的 {@code ext_audit_diff}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class CloudSystemExtAuditDiffAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-audit-diff 围栏占位符与核心默认参数")
    void shouldDeclareExtAuditDiffConfigurationFence() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.audit-diff.enabled"))
                .isEqualTo("${SOLID_EXT_AUDIT_DIFF_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.audit-diff.retention-days"))
                .isEqualTo("${SOLID_EXT_AUDIT_DIFF_RETENTION_DAYS:180}");
        assertThat(base.getProperty("ateng.solid.ext.audit-diff.cleanup-cron"))
                .isEqualTo("0 50 3 * * ?");
        assertThat(base.getProperty("ateng.solid.ext.audit-diff.max-trace-query-limit"))
                .isEqualTo(50);
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-audit-diff 时应当同步推导关闭底座、保持零装配/零建表/零菜单且 SPI 维持 Noop")
    void shouldStayCompletelyAbsentInCloudSystemWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_audit_diff_off_" + System.nanoTime()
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
                        "--ateng.solid.ext.audit-diff.enabled=false"
                )) {
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.audit-diff.enabled", Boolean.class)).isFalse();
            assertThat(ctx.containsBean("auditDiffTemplate")).isFalse();
            assertThat(ctx.containsBean("auditDiffQueryController")).isFalse();
            assertThat(ctx.containsBean("auditDiffCleanupScheduler")).isFalse();
            assertThat(ctx.getBean(AuditDiffService.class).isEnabled()).isFalse();

            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("audit-diff");

            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extAuditDiffFlywayRegistration");

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).doesNotContain("ext_audit_diff");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_audit_diff', 'flyway_schema_history_ext_audit_diff')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 60000 AND 60001",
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
