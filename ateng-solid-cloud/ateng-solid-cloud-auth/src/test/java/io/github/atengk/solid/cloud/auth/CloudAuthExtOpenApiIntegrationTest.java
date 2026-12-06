package io.github.atengk.solid.cloud.auth;

import cn.dev33.satoken.same.SaSameUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.dto.AdminProfileDTO;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ateng-solid-cloud-auth} 对 {@code ext-openapi} 的直连非空分组（仅 {@code 01-auth}）、
 * {@code dev} 静态文档有限白名单与 {@code /admin/**} 零信任 {@code Same-Token} 隔离、
 * 以及 Cloud 态 {@code enabledExtensions} 自动剔除 {@code "openapi"} 集成测试。
 *
 * @author Ateng
 * @since 2026-12-06
 */
@SpringBootTest(
        classes = SolidCloudAuthApplication.class,
        properties = {
                "ateng.solid.cloud.dubbo.consumer-enabled=false",
                "ateng.solid.tenant.enabled=false",
                "ateng.solid.ext.openapi.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "ateng.boot.satoken.same-token.excludes[0]=/actuator/**",
                "ateng.boot.satoken.same-token.excludes[1]=/error",
                "ateng.boot.satoken.same-token.excludes[2]=/favicon.ico",
                "ateng.boot.satoken.same-token.excludes[3]=/docs",
                "ateng.boot.satoken.same-token.excludes[4]=/doc",
                "ateng.boot.satoken.same-token.excludes[5]=/swagger-ui.html",
                "ateng.boot.satoken.same-token.excludes[6]=/swagger-ui/**",
                "ateng.boot.satoken.same-token.excludes[7]=/v3/api-docs/**",
                "ateng.boot.satoken.same-token.excludes[8]=/webjars/**",
                "ateng.boot.satoken.same-token.excludes[9]=/swagger-resources/**"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(CloudAuthExtOpenApiIntegrationTest.MockRemoteServicesConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CloudAuthExtOpenApiIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final long PLATFORM_USER_ID = 1L;
    private static final String DEMO_USERNAME = "superadmin";
    private static final String DEMO_PASSWORD = "Ateng@Login1";
    private static final String ENCODED_DEMO_PASSWORD = PasswordUtil.hash(DEMO_PASSWORD);

    @TestConfiguration
    static class MockRemoteServicesConfiguration {
        @Bean
        RemoteUserService remoteUserService() {
            return mock(RemoteUserService.class);
        }

        @Bean
        RemoteTenantService remoteTenantService() {
            return mock(RemoteTenantService.class);
        }

        @Bean
        RemotePermissionService remotePermissionService() {
            return mock(RemotePermissionService.class);
        }

        @Bean
        RemoteAuditLogService remoteAuditLogService() {
            return mock(RemoteAuditLogService.class);
        }

        @Bean
        RemoteExtensionService remoteExtensionService() {
            return mock(RemoteExtensionService.class);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private RemoteUserService remoteUserService;

    @Autowired
    private RemoteTenantService remoteTenantService;

    @Autowired
    private RemotePermissionService remotePermissionService;

    @Autowired
    private RemoteExtensionService remoteExtensionService;

    private final List<String> mintedTokens = new ArrayList<>();

    @BeforeEach
    void stubRemoteServices() {
        TenantAuthDTO platformTenant = TenantAuthDTO.builder()
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .tenantCode(SolidConstants.PLATFORM_TENANT_CODE)
                .tenantName("平台租户")
                .status(CommonStatusEnum.NORMAL.getCode())
                .build();
        when(remoteTenantService.getTenantByCode(SolidConstants.PLATFORM_TENANT_CODE)).thenReturn(platformTenant);
        when(remoteTenantService.getTenantById(SolidConstants.PLATFORM_TENANT_ID)).thenReturn(platformTenant);
        when(remoteTenantService.isTenantAvailable(SolidConstants.PLATFORM_TENANT_ID)).thenReturn(true);

        when(remoteUserService.getAuthUserByUsername(SolidConstants.PLATFORM_TENANT_ID, DEMO_USERNAME))
                .thenReturn(AdminAuthUserDTO.builder()
                        .userId(PLATFORM_USER_ID)
                        .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                        .username(DEMO_USERNAME)
                        .nickname("超级管理员")
                        .passwordHash(ENCODED_DEMO_PASSWORD)
                        .status(CommonStatusEnum.NORMAL.getCode())
                        .pwdUpdateTime(LocalDateTime.of(2026, 12, 6, 8, 0, 0))
                        .build());
        when(remoteUserService.getAdminProfile(SolidConstants.PLATFORM_TENANT_ID, PLATFORM_USER_ID))
                .thenReturn(AdminProfileDTO.builder()
                        .userId(PLATFORM_USER_ID)
                        .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                        .tenantName("平台租户")
                        .username(DEMO_USERNAME)
                        .nickname("超级管理员")
                        .pwdUpdateTime(LocalDateTime.of(2026, 12, 6, 8, 0, 0))
                        .build());
        when(remotePermissionService.getRoleKeysByUserId(SolidConstants.PLATFORM_TENANT_ID, PLATFORM_USER_ID))
                .thenReturn(List.of(SolidConstants.SUPER_ADMIN_ROLE));
        when(remotePermissionService.getPermissionsByRoleKey(
                SolidConstants.PLATFORM_TENANT_ID, SolidConstants.SUPER_ADMIN_ROLE))
                .thenReturn(List.of("*:*:*"));
        when(remoteExtensionService.listSystemExtensions()).thenReturn(List.of(
                ExtensionDescriptorDTO.builder().extensionId("openapi").monolithOnlyForFrontend(true).build()
        ));
    }

    @AfterEach
    void cleanupMintedTokens() {
        for (String token : mintedTokens) {
            try {
                LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE).logoutByTokenValue(token);
            } catch (Exception ignored) {
                // ignore
            }
        }
        mintedTokens.clear();
    }

    @Test
    @DisplayName("Cloud 认证壳启用 ext-openapi 时仅注册 01-auth 非空分组，静态文档豁免 Same-Token 而 /admin/** 仍强拦截")
    void shouldExposeAuthOnlyGroupAndKeepAdminSameTokenBoundary() throws Exception {
        assertThat(applicationContext.getBeansOfType(SolidExtensionDescriptor.class).values())
                .extracting(SolidExtensionDescriptor::getExtensionId)
                .contains("openapi");

        assertThat(applicationContext.getBeansOfType(GroupedOpenApi.class).values())
                .extracting(GroupedOpenApi::getGroup)
                .containsExactly("01-auth")
                .doesNotContain("02-system", "03-extensions", "default");

        // 1. 开发态静态文档路径无需 SA-SAME-TOKEN 即可访问
        mockMvc.perform(get("/v3/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.urls[0].name").value("01-认证中心"));
        mockMvc.perform(get("/v3/api-docs/01-auth"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.satoken-admin").exists());

        // 2. /admin/** 未携带 SA-SAME-TOKEN 仍被 SameTokenGlobalFilter 阻断返回 403
        mockMvc.perform(get("/admin/auth/info"))
                .andExpect(jsonPath("$.code").value(403));

        // 3. 经网关/Same-Token 正常登录并获取 /admin/auth/info：enabledExtensions 始终剔除 "openapi"
        String sameToken = SaSameUtil.getToken();
        MvcResult loginResult = mockMvc.perform(post("/admin/auth/login")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "tenantCode", SolidConstants.PLATFORM_TENANT_CODE,
                                "username", DEMO_USERNAME,
                                "password", DEMO_PASSWORD
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .path("data").path("tokenValue").asText();
        assertThat(token).isNotBlank();
        mintedTokens.add(token);

        MvcResult infoResult = mockMvc.perform(get("/admin/auth/info")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode extNode = objectMapper.readTree(infoResult.getResponse().getContentAsString())
                .path("data").path("enabledExtensions");
        assertThat(extNode.isArray()).isTrue();
        assertThat(extNode.toString()).doesNotContain("openapi");
    }

    @Test
    @DisplayName("Cloud 认证壳五档 YAML 与 Nacos 模板应当完整配置 EXT:OPENAPI_CFG 与 dev 有限 excludes")
    void shouldMatchFiveTierOpenApiFencesInCloudAuthYamlAndNacosTemplate() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadClassPathYaml(loader, "auth-base", "application.yml");
        PropertySource<?> dev = loadClassPathYaml(loader, "auth-dev", "application-dev.yml");
        PropertySource<?> testYaml = loadClassPathYaml(loader, "auth-test", "application-test.yml");
        PropertySource<?> prod = loadClassPathYaml(loader, "auth-prod", "application-prod.yml");
        PropertySource<?> example = loadClassPathYaml(loader, "auth-example", "application-local.example.yml");

        assertThat(base.getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:false}");
        assertThat(dev.getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:true}");
        assertThat(testYaml.getProperty("ateng.solid.ext.openapi.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("ateng.boot.openapi.enabled")).isEqualTo(false);
        assertThat(prod.getProperty("ateng.solid.ext.openapi.enabled")).isEqualTo(false);
        assertThat(example.getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:false}");

        List<String> excludes = readList(dev, "ateng.boot.satoken.same-token.excludes");
        assertThat(excludes).containsExactly(
                "/actuator/**",
                "/error",
                "/favicon.ico",
                "/docs",
                "/doc",
                "/swagger-ui.html",
                "/swagger-ui/**",
                "/v3/api-docs/**",
                "/webjars/**",
                "/swagger-resources/**"
        );
        assertThat(excludes).noneMatch(path -> path.startsWith("/admin"));

        Path nacosAuth = locateServerRoot().resolve("deploy/nacos/ateng-solid-cloud-auth.yaml");
        List<PropertySource<?>> nacosSources = loader.load("nacos-auth", new FileSystemResource(nacosAuth));
        assertThat(nacosSources).hasSize(1);
        assertThat(nacosSources.getFirst().getProperty("ateng.solid.ext.openapi.enabled"))
                .isEqualTo("${SOLID_EXT_OPENAPI_ENABLED:false}");
    }

    private static List<String> readList(PropertySource<?> source, String prefix) {
        List<String> items = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            Object val = source.getProperty(prefix + "[" + i + "]");
            if (val == null) {
                break;
            }
            items.add(String.valueOf(val));
        }
        return items;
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
