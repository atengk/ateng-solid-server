package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.cloud.system.facade.RemoteSocialBindingDubboFacade;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-auth-social} 的开关围栏、零 OAuth 密钥原则，
 * 以及在默认关闭态（{@code enabled=false}）下的零建表、零控制器装配与门面 Fail-Closed {@code 113001} 保护。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class CloudSystemExtAuthSocialAssemblyIntegrationTest {

    @Test
    @DisplayName("Cloud 系统壳 YAML 与 Nacos 模板应当仅声明开关且严禁包含任何 OAuth 密钥或 ateng.boot.social")
    void shouldDeclareDisabledToggleWithoutOAuthSecrets() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

        PropertySource<?> base = loadClassPathYaml(loader, "cloud-system-base", "application.yml");
        assertThat(base.getProperty("ateng.solid.ext.auth-social.enabled"))
                .isEqualTo("${SOLID_EXT_AUTH_SOCIAL_ENABLED:false}");
        assertZeroOAuthSecrets(base);

        PropertySource<?> localExample = loadClassPathYaml(loader, "cloud-system-local-example",
                "application-local.example.yml");
        assertThat(localExample.getProperty("ateng.solid.ext.auth-social.enabled"))
                .isEqualTo("${SOLID_EXT_AUTH_SOCIAL_ENABLED:false}");
        assertZeroOAuthSecrets(localExample);

        Path nacosSystem = locateServerRoot().resolve("deploy/nacos/ateng-solid-cloud-system.yaml");
        List<PropertySource<?>> nacosSources = loader.load("nacos-system", new FileSystemResource(nacosSystem));
        assertThat(nacosSources).hasSize(1);
        assertThat(nacosSources.getFirst().getProperty("ateng.solid.ext.auth-social.enabled"))
                .isEqualTo("${SOLID_EXT_AUTH_SOCIAL_ENABLED:false}");
        assertZeroOAuthSecrets(nacosSources.getFirst());
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-auth-social 时应当保持零装配、零建表且 Dubbo 门面 Fail-Closed 抛 113001")
    void shouldStayAbsentAndFailClosedInCloudSystemWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_social_off_" + System.nanoTime()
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
                        "--ateng.solid.ext.auth-social.enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extAuthSocialFlywayRegistration");
            assertThat(ctx.containsBean("socialBindingController")).isFalse();
            assertThat(ctx.containsBean("socialBindingStorageService")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_user_social', 'flyway_schema_history_ext_auth_social')",
                    Integer.class
            );
            assertThat(tableCount).isZero();

            RemoteSocialBindingDubboFacade facade = ctx.getBean(RemoteSocialBindingDubboFacade.class);
            assertThatThrownBy(() -> facade.findByIdentity(0L, "github", "", "gh-1"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED.getCode());
        }
    }

    private static void assertZeroOAuthSecrets(PropertySource<?> source) {
        assertThat(source).isInstanceOf(EnumerablePropertySource.class);
        for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
            assertThat(name).doesNotStartWith("ateng.boot.social.");
            assertThat(name).doesNotStartWith("ateng.solid.ext.auth-social.providers");
        }
    }

    private static PropertySource<?> loadClassPathYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static Path locateServerRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && current != null; i++) {
            if (java.nio.file.Files.isRegularFile(current.resolve("pom.xml"))
                    && java.nio.file.Files.isRegularFile(current.resolve("ateng-solid-cloud/pom.xml"))) {
                return current;
            }
            if (java.nio.file.Files.isRegularFile(current.resolve("ateng-solid-server/pom.xml"))) {
                return current.resolve("ateng-solid-server");
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法定位 ateng-solid-server 仓库根目录");
    }
}
