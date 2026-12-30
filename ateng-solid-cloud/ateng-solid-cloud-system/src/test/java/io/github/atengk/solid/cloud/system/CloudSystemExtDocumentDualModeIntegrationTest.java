package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.spi.document.SolidDocumentService;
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
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-document} 扩展的配置围栏声明一致性，
 * 以及在 {@code enabled=false} / {@code enabled=true} 双态下的同源装配与 {@code SpringEL} 安全基线。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class CloudSystemExtDocumentDualModeIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-document 占位符、03:55 清理 Cron 与 7 项 PDF 口令排除参数")
    void shouldDeclareExtDocumentPlaceholdersAndPasswordExclusions() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.document.enabled"))
                .isEqualTo("${SOLID_EXT_DOCUMENT_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.document.upload-mode"))
                .isEqualTo("${SOLID_EXT_DOCUMENT_UPLOAD_MODE:AUTO}");
        assertThat(base.getProperty("ateng.solid.ext.document.cleanup-cron"))
                .isEqualTo("0 55 3 * * ?");
        assertThat(base.getProperty("ateng.solid.ext.document.gotenberg.enabled"))
                .isEqualTo("${SOLID_DOCUMENT_GOTENBERG_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.document.gotenberg.read-timeout"))
                .isEqualTo("60s");

        List<String> excludeParams = new ArrayList<>();
        for (int i = 0; i < 128; i++) {
            Object val = base.getProperty("ateng.boot.web.operate-log.default-exclude-params[" + i + "]");
            if (val == null) {
                break;
            }
            excludeParams.add(val.toString());
        }
        assertThat(excludeParams).contains(
                "sourcePassword", "ownerPassword", "userPassword",
                "newOwnerPassword", "newUserPassword", "pdfPassword", "decryptPassword"
        );
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-document 时保持零装配、零建表、零菜单且 SpringEL 锁死 false")
    void shouldStayAbsentWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_doc_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false)) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("document");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extDocumentFlywayRegistration");
            assertThat(ctx.containsBean("docCapabilityController")).isFalse();
            assertThat(ctx.containsBean("docTemplateController")).isFalse();
            assertThat(ctx.containsBean("docSealController")).isFalse();
            assertThat(ctx.containsBean("docGovernController")).isFalse();
            assertThat(ctx.containsBean("docRecordController")).isFalse();
            assertThat(ctx.getBean(SolidDocumentService.class).isEnabled()).isFalse();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.document.word.spring-el-enabled", Boolean.class))
                    .isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_doc_template','ext_doc_seal','ext_doc_record','flyway_schema_history_ext_document')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 63000 AND 63012",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(seedMenuCount).isZero();
        }
    }

    @Test
    @DisplayName("Cloud 系统壳启用 ext-document 时完整装配 3 表、13 菜单、5 个控制器、清理调度器与真实文档 SPI")
    void shouldAssembleFullyWhenEnabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_doc_on_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true)) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            ExtensionDescriptorDTO descriptor = extensionFacade.listSystemExtensions().stream()
                    .filter(item -> "document".equals(item.getExtensionId()))
                    .findFirst()
                    .orElse(null);
            assertThat(descriptor).isNotNull();
            assertThat(descriptor.isExposeBeforeLogin()).isFalse();
            assertThat(descriptor.isTenantPackageGated()).isTrue();

            FlywayModuleRegistration registration = ctx.getBeansOfType(FlywayModuleRegistration.class)
                    .get("extDocumentFlywayRegistration");
            assertThat(registration).isNotNull();
            assertThat(registration.getOrder()).isEqualTo(230);

            assertThat(ctx.containsBean("docCapabilityController")).isTrue();
            assertThat(ctx.containsBean("docTemplateController")).isTrue();
            assertThat(ctx.containsBean("docSealController")).isTrue();
            assertThat(ctx.containsBean("docGovernController")).isTrue();
            assertThat(ctx.containsBean("docRecordController")).isTrue();
            assertThat(ctx.containsBean("documentCleanupScheduler")).isTrue();
            assertThat(ctx.containsBean("extDocumentGlobalSearchProvider")).isTrue();

            SolidDocumentService docService = ctx.getBean(SolidDocumentService.class);
            assertThat(docService.isEnabled()).isTrue();
            assertThat(docService.isPdfConvertAvailable()).isFalse();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.document.word.spring-el-enabled", Boolean.class))
                    .isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_doc_template','ext_doc_seal','ext_doc_record','flyway_schema_history_ext_document')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 63000 AND 63012",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(4);
            assertThat(seedMenuCount).isEqualTo(13);
        }
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean documentEnabled) {
        return new SpringApplicationBuilder(SolidCloudSystemApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.boot.mybatis-plus.crypto.secret-key=0123456789abcdef0123456789abcdef",
                        "--ateng.solid.ext.document.enabled=" + documentEnabled
                );
    }

    private static PropertySource<?> loadSingleYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }
}
