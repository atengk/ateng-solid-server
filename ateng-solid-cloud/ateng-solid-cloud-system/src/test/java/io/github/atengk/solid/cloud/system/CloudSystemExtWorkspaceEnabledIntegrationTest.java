package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 {@code ateng-solid-cloud-system} 开启 {@code ateng.solid.ext.workspace.enabled=true} 后，
 * 对称装配 {@code ext-workspace} 模块、执行 Flyway {@code 290} 3+1 表迁移并保持零 {@code sys_menu} 种子、
 * 通过 {@link RemoteExtensionDubboFacade} 导出 {@code "workspace"} 非租户套餐门控描述符、
 * 注册 {@code COLLEAGUE}/{@code WORKSPACE} 全局检索提供者，并受 {@code Same-Token} 与登录态双重零信任防线保护。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.boot.mybatis-plus.crypto.secret-key=0123456789abcdef0123456789abcdef",
                "ateng.solid.ext.workspace.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_workspace_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtWorkspaceEnabledIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("开启 ext-workspace 时 Cloud 系统壳应当导出 workspace、初始化 3+1 表零菜单并受 Same-Token 防护")
    void shouldExposeExtWorkspaceDescriptorAndProtectedEndpointsInCloudSystem() throws Exception {
        // 1. 校验 Dubbo 扩展描述符导出（非租户套餐门控、双模式可用）、Flyway 290 注册与双检索 Provider 装配
        RemoteExtensionDubboFacade extensionFacade = applicationContext.getBean(RemoteExtensionDubboFacade.class);
        List<ExtensionDescriptorDTO> systemExtensions = extensionFacade.listSystemExtensions();
        assertThat(systemExtensions)
                .anySatisfy(descriptor -> {
                    assertThat(descriptor.getExtensionId()).isEqualTo("workspace");
                    assertThat(descriptor.isExposeBeforeLogin()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isFalse();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                });
        assertThat(applicationContext.getBeansOfType(FlywayModuleRegistration.class))
                .containsKey("extWorkspaceFlywayRegistration");

        List<String> providerCategories = applicationContext.getBeansOfType(SolidGlobalSearchProvider.class)
                .values().stream()
                .map(SolidGlobalSearchProvider::getCategory)
                .toList();
        assertThat(providerCategories)
                .contains(SolidGlobalSearchCategories.COLLEAGUE, SolidGlobalSearchCategories.WORKSPACE);

        // 2. 校验 Flyway 290 独占 3+1 表与预留 69000~69999 零菜单种子
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_ws_note", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_ws_todo", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_ws_snippet", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_ws_sync_cursor", Integer.class)).isZero();

        Integer reservedMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 69000 AND 69999",
                Integer.class
        );
        assertThat(reservedMenuCount).isZero();

        // 3. 无 SA-SAME-TOKEN 拒绝穿透
        mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/admin/ext/workspace/directory/depts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/admin/ext/workspace/search").param("keyword", "superadmin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 4. 仅携带 SA-SAME-TOKEN 但未登录返回 401
        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mockMvc.perform(get("/admin/ext/workspace/directory/depts")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mockMvc.perform(get("/admin/ext/workspace/search")
                        .param("keyword", "superadmin")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        // 5. 携带 SA-SAME-TOKEN 与已登录员工令牌可正常访问同步拉取、只读通讯录与全局聚合检索
        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        String adminToken = mintSuperAdminToken(superAdminId);
        try {
            mockMvc.perform(post("/admin/ext/workspace/sync/pull")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.nextCursor").value(0))
                    .andExpect(jsonPath("$.data.hasMore").value(false));

            mockMvc.perform(get("/admin/ext/workspace/directory/depts")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").isArray());

            mockMvc.perform(get("/admin/ext/workspace/directory/colleagues/page")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.records").isArray());

            mockMvc.perform(get("/admin/ext/workspace/search")
                            .param("keyword", "superadmin")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.keyword").value("superadmin"))
                    .andExpect(jsonPath("$.data.groups").isArray())
                    .andExpect(jsonPath("$.data.degradedCategories").isEmpty());
        } finally {
            LoginHelper.logoutByTokenValue(SolidConstants.ADMIN_LOGIN_TYPE, adminToken);
        }
    }

    private static String mintSuperAdminToken(Long userId) {
        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        String compositeId = LoginHelper.buildCompositeLoginId(
                String.valueOf(SolidConstants.PLATFORM_TENANT_ID),
                String.valueOf(userId)
        );
        String token = stpLogic.createLoginSession(compositeId);
        LoginUser loginUser = LoginUser.builder()
                .userId(String.valueOf(userId))
                .userAccount("superadmin")
                .userName("superadmin")
                .userType(SolidConstants.ADMIN_LOGIN_TYPE)
                .tenantId(String.valueOf(SolidConstants.PLATFORM_TENANT_ID))
                .roles(Set.of(SolidConstants.SUPER_ADMIN_ROLE))
                .permissions(Collections.emptySet())
                .build();
        stpLogic.getSessionByLoginId(compositeId).set("login_user", JsonUtil.toJsonString(loginUser));
        return token;
    }
}
