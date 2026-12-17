package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDefinition;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDescriptor;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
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
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-pay} 扩展的配置围栏声明一致性，
 * 以及在 {@code enabled=false} / {@code enabled=true} 双态下的装配行为。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class CloudSystemExtPayDualModeIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-pay 占位符、XSS 排除与 prod 禁用 MOCK 基线")
    void shouldDeclareExtPayPlaceholdersAndProdSecurityBaseline() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.pay.enabled"))
                .isEqualTo("${SOLID_EXT_PAY_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.pay.allow-mock-in-prod"))
                .isEqualTo("${SOLID_EXT_PAY_ALLOW_MOCK_IN_PROD:false}");
        assertThat(base.getProperty("ateng.boot.web.xss.exclude-urls[0]"))
                .isEqualTo("/public/ext/pay/notify/**");
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-pay 时保持零装配、零建表、零菜单且网关门面不可用")
    void shouldStayAbsentWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_pay_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false)) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("pay");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extPayFlywayRegistration");
            assertThat(ctx.containsBean("payMerchantController")).isFalse();
            assertThat(ctx.containsBean("payReconcileController")).isFalse();
            assertThat(ctx.containsBean("payPublicNotifyController")).isFalse();
            assertThat(ctx.getBean(PayGatewayService.class).isAvailable()).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_pay_merchant','ext_pay_order','ext_pay_refund','ext_pay_notify_log',"
                            + "'ext_pay_reconcile_batch','ext_pay_reconcile_diff','flyway_schema_history_ext_pay')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 65000 AND 65011",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(seedMenuCount).isZero();
        }
    }

    @Test
    @DisplayName("Cloud 系统壳启用 ext-pay 时完整装配 6 表、12 菜单、7 个控制器、Webhook 目录与真实 PayGatewayService")
    void shouldAssembleFullyWhenEnabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_pay_on_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true)) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .contains("pay");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .containsKey("extPayFlywayRegistration");
            assertThat(ctx.containsBean("payMerchantController")).isTrue();
            assertThat(ctx.containsBean("payOrderController")).isTrue();
            assertThat(ctx.containsBean("payRefundController")).isTrue();
            assertThat(ctx.containsBean("payNotifyLogController")).isTrue();
            assertThat(ctx.containsBean("payReconcileController")).isTrue();
            assertThat(ctx.containsBean("paySandboxController")).isTrue();
            assertThat(ctx.containsBean("payPublicNotifyController")).isTrue();
            assertThat(ctx.getBean(PayGatewayService.class).isAvailable()).isTrue();

            List<String> webhookEvents = ctx.getBeansOfType(OpenWebhookEventDescriptor.class).values().stream()
                    .flatMap(d -> d.getEventDefinitions().stream())
                    .map(OpenWebhookEventDefinition::eventType)
                    .toList();
            assertThat(webhookEvents).contains("pay.order.succeeded", "pay.order.closed", "pay.refund.succeeded");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_pay_merchant','ext_pay_order','ext_pay_refund','ext_pay_notify_log',"
                            + "'ext_pay_reconcile_batch','ext_pay_reconcile_diff','flyway_schema_history_ext_pay')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 65000 AND 65011",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(7);
            assertThat(seedMenuCount).isEqualTo(12);
        }
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean payEnabled) {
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
                        "--ateng.solid.ext.pay.enabled=" + payEnabled
                );
    }

    private static PropertySource<?> loadSingleYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }
}
