package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.satoken.defense.LoginFailureLockService;
import io.github.atengk.solid.TenantAndPackageTestFixtures.TenantSeedSpec;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.entity.SysTenantPackageMenu;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static io.github.atengk.solid.TenantAndPackageTestFixtures.loginAndGetToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 单体启动壳注入合成 {@link SolidExtensionDescriptor} 与多体系 {@link AuthGrantHandler} 的能力探测端到端集成测试。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@SpringBootTest(
        classes = SolidApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.solid.auth.captcha-enabled=false",
                "spring.datasource.url=jdbc:h2:mem:extension_capability_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@Import(ExtensionCapabilityMockMvcTest.SyntheticExtensionConfig.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExtensionCapabilityMockMvcTest {

    private static final long MENU_EXT_NOTICE_ID = 39001L;
    private static final long PKG_WITH_NOTICE_ID = 39011L;
    private static final long PKG_WITHOUT_NOTICE_ID = 39012L;
    private static final long TENANT_WITH_NOTICE_ID = 39101L;
    private static final long TENANT_WITHOUT_NOTICE_ID = 39102L;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private LoginFailureLockService loginFailureLockService;
    @Autowired
    private SysMenuMapper sysMenuMapper;
    @Autowired
    private SysTenantPackageMapper sysTenantPackageMapper;
    @Autowired
    private SysTenantPackageMenuMapper sysTenantPackageMenuMapper;
    @Autowired
    private SysTenantMapper sysTenantMapper;
    @Autowired
    private SysDeptMapper sysDeptMapper;
    @Autowired
    private SysRoleMapper sysRoleMapper;
    @Autowired
    private SysRoleMenuMapper sysRoleMenuMapper;
    @Autowired
    private SysUserMapper sysUserMapper;
    @Autowired
    private SysUserRoleMapper sysUserRoleMapper;

    @BeforeAll
    void setUpFixtures() {
        loginFailureLockService.clearLocalMemory();

        TenantContextHolder.runWithoutTenant(() -> {
            SysMenu extMenu = new SysMenu();
            extMenu.setId(MENU_EXT_NOTICE_ID);
            extMenu.setParentId(0L);
            extMenu.setMenuType("C");
            extMenu.setTitle("通知公告扩展");
            extMenu.setName("ExtNoticeIndex");
            extMenu.setPath("/ext/notice");
            extMenu.setComponent("ext/notice/index");
            extMenu.setPerms("ext:notice:list");
            extMenu.setIcon("Bell");
            extMenu.setSort(99);
            extMenu.setVisible(0);
            extMenu.setStatus(CommonStatusEnum.NORMAL.getCode());
            extMenu.setKeepAlive(1);
            extMenu.setIsExternal(0);
            extMenu.setPlatformOnly(0);
            sysMenuMapper.insert(extMenu);

            insertPackageWithMenus(PKG_WITH_NOTICE_ID, "含扩展公告套餐", List.of(1000L, 1100L, 1101L, MENU_EXT_NOTICE_ID));
            insertPackageWithMenus(PKG_WITHOUT_NOTICE_ID, "基础无扩展套餐", List.of(1000L, 1100L, 1101L));
        });

        TenantAndPackageTestFixtures.seedTenantWithRole(
                new TenantSeedSpec(
                        TENANT_WITH_NOTICE_ID,
                        "T39101",
                        "已购扩展租户",
                        PKG_WITH_NOTICE_ID,
                        39201L,
                        39301L,
                        39401L,
                        "ext_alpha_admin",
                        List.of(1000L, 1100L, 1101L, MENU_EXT_NOTICE_ID)
                ),
                sysTenantMapper,
                sysDeptMapper,
                sysRoleMapper,
                sysRoleMenuMapper,
                sysUserMapper,
                sysUserRoleMapper
        );
        TenantAndPackageTestFixtures.seedTenantWithRole(
                new TenantSeedSpec(
                        TENANT_WITHOUT_NOTICE_ID,
                        "T39102",
                        "未购扩展租户",
                        PKG_WITHOUT_NOTICE_ID,
                        39202L,
                        39302L,
                        39402L,
                        "ext_beta_admin",
                        List.of(1000L, 1100L, 1101L)
                ),
                sysTenantMapper,
                sysDeptMapper,
                sysRoleMapper,
                sysRoleMenuMapper,
                sysUserMapper,
                sysUserRoleMapper
        );
    }

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
        loginFailureLockService.clearLocalMemory();
    }

    @Test
    @DisplayName("未登录 /login-config 仅暴露登录扩展且隔离非 admin 授权方式，同时保持 /captcha 完全向后兼容")
    void shouldExposeMinimalLoginConfigAndPreserveCaptchaCompatibility() throws Exception {
        MvcResult loginConfigResult = mockMvc.perform(get("/admin/auth/login-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.tenantEnabled").value(true))
                .andExpect(jsonPath("$.data.captchaEnabled").value(false))
                .andExpect(jsonPath("$.data.enabledGrantTypes.length()").value(1))
                .andExpect(jsonPath("$.data.enabledGrantTypes[0]").value("password"))
                .andExpect(jsonPath("$.data.loginExtensions.length()").value(1))
                .andExpect(jsonPath("$.data.loginExtensions[0].id").value("demo-login-ext"))
                .andExpect(jsonPath("$.data.loginExtensions[0].metadata.provider").value("demo-sso"))
                .andExpect(jsonPath("$.data.loginExtensions[0].metadata.label").value("企业演示登录"))
                .andReturn();

        String loginConfigBody = loginConfigResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(loginConfigBody)
                .doesNotContain("notice")
                .doesNotContain("local-only")
                .doesNotContain("sms");

        mockMvc.perform(get("/admin/auth/captcha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.tenantEnabled").value(true))
                .andExpect(jsonPath("$.data.captchaKey").value(""))
                .andExpect(jsonPath("$.data.imageBase64").value(""))
                .andExpect(jsonPath("$.data.expireSeconds").value(0));
    }

    @Test
    @DisplayName("super_admin 常态与跨租户观察态个人扩展均按归属平台租户 0 收口，普通租户严格按套餐三前缀门禁裁剪")
    void shouldResolveEnabledExtensionsByOwnerTenantAndPackageBoundary() throws Exception {
        String superToken = loginAndGetToken(mockMvc, objectMapper, "000000", "superadmin", "Ateng@Test2026");
        String alphaToken = loginAndGetToken(mockMvc, objectMapper, "T39101", "ext_alpha_admin", "Ateng@34001");
        String betaToken = loginAndGetToken(mockMvc, objectMapper, "T39102", "ext_beta_admin", "Ateng@34001");
        try {
            List<String> superNormalExtensions = fetchEnabledExtensions(superToken, null);
            assertThat(superNormalExtensions).containsExactly("demo-login-ext", "notice", "local-only");

            MvcResult observedResult = mockMvc.perform(get("/admin/auth/info")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(TENANT_WITHOUT_NOTICE_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.tenantId").value(String.valueOf(TENANT_WITHOUT_NOTICE_ID)))
                    .andReturn();
            List<String> observedExtensions = extractStringList(observedResult, "enabledExtensions");
            assertThat(observedExtensions).containsExactly("demo-login-ext", "notice", "local-only");

            List<String> alphaExtensions = fetchEnabledExtensions(alphaToken, null);
            assertThat(alphaExtensions).containsExactly("demo-login-ext", "notice", "local-only");

            List<String> betaExtensions = fetchEnabledExtensions(betaToken, null);
            assertThat(betaExtensions)
                    .containsExactly("demo-login-ext", "local-only")
                    .doesNotContain("notice");
        } finally {
            logoutQuietly(superToken);
            logoutQuietly(alphaToken);
            logoutQuietly(betaToken);
        }
    }

    private void insertPackageWithMenus(long packageId, String packageName, List<Long> menuIds) {
        SysTenantPackage pkg = new SysTenantPackage();
        pkg.setId(packageId);
        pkg.setPackageName(packageName);
        pkg.setMenuCheckStrictly(1);
        pkg.setStatus(CommonStatusEnum.NORMAL.getCode());
        sysTenantPackageMapper.insert(pkg);

        for (Long menuId : menuIds) {
            SysTenantPackageMenu pm = new SysTenantPackageMenu();
            pm.setPackageId(packageId);
            pm.setMenuId(menuId);
            sysTenantPackageMenuMapper.insert(pm);
        }
    }

    private List<String> fetchEnabledExtensions(String token, String tenantHeader) throws Exception {
        var request = get("/admin/auth/info").header("satoken-admin", token);
        if (tenantHeader != null) {
            request.header("X-Tenant-Id", tenantHeader);
        }
        MvcResult result = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return extractStringList(result, "enabledExtensions");
    }

    private List<String> extractStringList(MvcResult result, String fieldName) throws Exception {
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode arrayNode = root.path("data").path(fieldName);
        assertThat(arrayNode.isArray()).isTrue();
        return objectMapper.convertValue(
                arrayNode,
                objectMapper.getTypeFactory().constructCollectionType(List.class, String.class)
        );
    }

    private void logoutQuietly(String token) throws Exception {
        mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", token))
                .andExpect(status().isOk());
    }

    /**
     * 合成扩展描述符与非管理端授权处理器配置，验证端到端探测、裁剪与多体系隔离契约。
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class SyntheticExtensionConfig {

        @Bean
        SolidExtensionDescriptor demoLoginExtDescriptor() {
            return new SolidExtensionDescriptor() {
                @Override
                public String getExtensionId() {
                    return "demo-login-ext";
                }

                @Override
                public boolean exposeBeforeLogin() {
                    return true;
                }

                @Override
                public Map<String, Object> getBeforeLoginMetadata() {
                    return Map.of("provider", "demo-sso", "label", "企业演示登录");
                }
            };
        }

        @Bean
        SolidExtensionDescriptor noticeExtDescriptor() {
            return new SolidExtensionDescriptor() {
                @Override
                public String getExtensionId() {
                    return "notice";
                }

                @Override
                public boolean isTenantPackageGated() {
                    return true;
                }
            };
        }

        @Bean
        SolidExtensionDescriptor localOnlyExtDescriptor() {
            return new SolidExtensionDescriptor() {
                @Override
                public String getExtensionId() {
                    return "local-only";
                }

                @Override
                public boolean isMonolithOnlyForFrontend() {
                    return true;
                }
            };
        }

        @Bean
        AuthGrantHandler memberPasswordGrantHandler() {
            return new AuthGrantHandler() {
                @Override
                public String getLoginType() {
                    return "member";
                }

                @Override
                public String getGrantType() {
                    return "password";
                }

                @Override
                public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
                    return null;
                }
            };
        }

        @Bean
        AuthGrantHandler memberSmsGrantHandler() {
            return new AuthGrantHandler() {
                @Override
                public String getLoginType() {
                    return "member";
                }

                @Override
                public String getGrantType() {
                    return "sms";
                }

                @Override
                public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
                    return null;
                }
            };
        }
    }
}
