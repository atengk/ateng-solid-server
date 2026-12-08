package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 开发期接口文档扩展（{@code ext-openapi}）单体双态开关隔离、非空动态分组、
 * {@code satoken-admin} 安全方案及 {@code prod} 三重熔断集成测试。
 *
 * @author Ateng
 * @since 2026-12-06
 */
class ExtOpenApiLifecycleAndGuardIntegrationTest {

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配且文档端点返回 404")
    void shouldReturn404AndExcludeExtensionWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_openapi_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("openapi");
            assertThat(ctx.getBeansOfType(GroupedOpenApi.class)).isEmpty();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.openapi.enabled", Boolean.class)).isFalse();
            assertThat(ctx.getEnvironment().getProperty("springdoc.api-docs.enabled", Boolean.class)).isFalse();
            assertThat(ctx.getEnvironment().getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isFalse();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            mockMvc.perform(get("/swagger-ui/index.html"))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/docs"))
                    .andExpect(status().isNotFound());

            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.loginExtensions").isEmpty());

            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            MvcResult infoRes = mockMvc.perform(get("/admin/auth/info")
                            .header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode extensions = mapper.readTree(infoRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("enabledExtensions");
            assertThat(extensions.toString()).doesNotContain("openapi");
        }
    }

    @Test
    @DisplayName("开启态且无业务扩展启用时：返回 openapi 能力、自动隐藏空 03-extensions 分组且对齐 satoken-admin")
    void shouldExposeNonEmptyGroupsAndSaTokenAdminWhenEnabledWithoutExtensions() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_openapi_on_min_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .contains("openapi");
            assertThat(ctx.getBeansOfType(GroupedOpenApi.class).values())
                    .extracting(GroupedOpenApi::getGroup)
                    .containsExactlyInAnyOrder("01-auth", "02-system")
                    .doesNotContain("03-extensions", "default");

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            // 登录前能力不泄露 openapi
            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.loginExtensions").isEmpty());

            // 登录后 AdminProfileVO 包含 openapi
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/auth/info")
                            .header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledExtensions[0]").value("openapi"));

            // 静态文档与分组描述可匿名读取（保障 B1 iframe 加载）
            mockMvc.perform(get("/v3/api-docs/swagger-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.urls").isArray());

            MvcResult authDocRes = mockMvc.perform(get("/v3/api-docs/01-auth"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode authDoc = mapper.readTree(authDocRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(authDoc.path("components").path("securitySchemes").has("satoken-admin")).isTrue();
            assertThat(authDoc.path("components").path("securitySchemes").has("satoken")).isFalse();

            mockMvc.perform(get("/v3/api-docs/02-system"))
                    .andExpect(status().isOk());

            // 业务接口未携带令牌仍强拒绝（HTTP 200 + Result 401）
            mockMvc.perform(get("/admin/system/user/page"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    @Test
    @DisplayName("开启态且装配业务扩展时应当自动激活 03-extensions 非空分组")
    void shouldRegisterExtensionsGroupWhenBusinessExtensionEnabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_openapi_on_ext_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            assertThat(ctx.getBeansOfType(GroupedOpenApi.class).values())
                    .extracting(GroupedOpenApi::getGroup)
                    .containsExactlyInAnyOrder("01-auth", "02-system", "03-extensions");

            MockMvc mockMvc = buildMockMvc(ctx);
            MvcResult extDocRes = mockMvc.perform(get("/v3/api-docs/03-extensions"))
                    .andExpect(status().isOk())
                    .andReturn();
            String body = extDocRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(body).contains("/admin/ext/file");
        }
    }

    @Test
    @DisplayName("prod 配置文件硬锁全关闭且运行期强开任一文档开关必须 Fail-Fast 阻断启动")
    void shouldLockProdYamlFalseAndFailFastOnProdStartupOverride() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> prodSources = loader.load("prod", new ClassPathResource("application-prod.yml"));
        assertThat(prodSources).hasSize(1);
        PropertySource<?> prod = prodSources.getFirst();
        assertThat(prod.getProperty("ateng.solid.ext.openapi.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("ateng.boot.openapi.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("springdoc.api-docs.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("springdoc.swagger-ui.enabled")).isEqualTo(false);

        assertThatThrownBy(() -> new SpringApplicationBuilder(SolidApplication.class)
                .profiles("prod")
                .run(
                        "--spring.profiles.active=prod",
                        "--spring.main.web-application-type=none",
                        "--ateng.solid.ext.openapi.enabled=true"
                ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ateng.solid.ext.openapi.enabled");
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean openApiEnabled,
            boolean fileExtensionEnabled
    ) {
        return new SpringApplicationBuilder(SolidApplication.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=false",
                        "--ateng.boot.mybatis-plus.tenant.enabled=false",
                        "--ateng.solid.ext.file.enabled=" + fileExtensionEnabled,
                        "--ateng.solid.ext.notice.enabled=false",
                        "--ateng.solid.ext.openapi.enabled=" + openApiEnabled
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }
}
