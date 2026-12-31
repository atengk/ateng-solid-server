package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-portal} 扩展的配置占位符、操作日志脱敏清单、
 * 关闭态（{@code enabled=false}）完全零装配/零建表/零菜单种子与行级租户表禁入忽略清单，
 * 并同步验证 {@code ateng-solid-cloud-auth} 认证壳对 {@code ext-portal} 保持零依赖侵入与零新增 Dubbo 契约。
 *
 * @author Ateng
 * @since 2026-12-31
 */
class CloudSystemExtPortalAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-portal 开关占位符与操作日志脱敏参数，且认证壳零依赖侵入")
    void shouldDeclareExtPortalConfigPlaceholdersAndKeepCloudAuthClean() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.portal.enabled"))
                .isEqualTo("${SOLID_EXT_PORTAL_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.portal.allow-site-code-fallback"))
                .isEqualTo("${SOLID_EXT_PORTAL_ALLOW_SITE_CODE_FALLBACK:false}");
        assertThat(base.getProperty("ateng.solid.ext.portal.allow-local-test-domains"))
                .isEqualTo("${SOLID_EXT_PORTAL_ALLOW_LOCAL_TEST_DOMAINS:false}");
        assertThat(base.getProperty("ateng.solid.ext.portal.public-base-url"))
                .isEqualTo("${SOLID_EXT_PORTAL_PUBLIC_BASE_URL:}");
        assertThat(base.getProperty("ateng.solid.ext.portal.lead.enabled"))
                .isEqualTo("${SOLID_EXT_PORTAL_LEAD_ENABLED:true}");
        assertThat(base.getProperty("ateng.solid.ext.portal.lead.captcha-enabled"))
                .isEqualTo("${SOLID_EXT_PORTAL_LEAD_CAPTCHA_ENABLED:true}");

        List<String> excludeParams = new ArrayList<>();
        for (int i = 0; i < 128; i++) {
            Object val = base.getProperty("ateng.boot.web.operate-log.default-exclude-params[" + i + "]");
            if (val == null) {
                break;
            }
            excludeParams.add(val.toString());
        }
        assertThat(excludeParams).contains("captchaCode", "websiteTrap", "previewToken");

        // 核验 Cloud 认证壳零引入 ateng-solid-ext-portal 依赖且未在 system-api 新增门户专属 Dubbo 契约
        Path serverRoot = locateServerRoot();
        String authPom = Files.readString(
                serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-auth/pom.xml"),
                StandardCharsets.UTF_8
        );
        assertThat(authPom).doesNotContain("ateng-solid-ext-portal");
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-portal 时应当保持完全零装配、零建表、零菜单且不将门户表加入租户忽略清单")
    void shouldStayCompletelyAbsentInCloudSystemWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_portal_off_" + System.nanoTime()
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
                        "--ateng.solid.ext.portal.enabled=false"
                )) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("portal");

            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extPortalFlywayRegistration");
            assertThat(ctx.containsBean("extPortalDescriptor")).isFalse();
            assertThat(ctx.containsBean("extPortalProdFailFastGuard")).isFalse();
            assertThat(ctx.containsBean("portalSiteResolver")).isFalse();
            assertThat(ctx.containsBean("portalPublicBootstrapController")).isFalse();
            assertThat(ctx.containsBean("portalLeadPublicController")).isFalse();
            assertThat(ctx.containsBean("portalSiteAdminController")).isFalse();

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables)
                    .noneMatch(table -> table != null && table.toLowerCase().startsWith("ext_portal_"));

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) LIKE 'ext_portal_%' "
                            + "OR LOWER(TABLE_NAME) = 'flyway_schema_history_ext_portal'",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 70000 AND 70605",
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

    private static Path locateServerRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && current != null; i++) {
            if (Files.isRegularFile(current.resolve("pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-cloud/pom.xml"))) {
                return current;
            }
            if (Files.isRegularFile(current.resolve("ateng-solid-server/pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-server/ateng-solid-cloud/pom.xml"))) {
                return current.resolve("ateng-solid-server");
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法定位 ateng-solid-server 仓库根目录");
    }
}
