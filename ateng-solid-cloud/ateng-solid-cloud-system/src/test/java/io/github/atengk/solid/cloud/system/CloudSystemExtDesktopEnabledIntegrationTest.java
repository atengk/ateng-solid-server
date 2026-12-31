package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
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
 * 验证 {@code ateng-solid-cloud-system} 开启 {@code ateng.solid.ext.desktop.enabled=true} 后，
 * 对称装配 {@code ext-desktop} 模块、执行 Flyway {@code 280} 双表与 {@code 68000~68204} 12 条菜单种子迁移、
 * 通过 {@link RemoteExtensionDubboFacade} 导出 {@code "desktop"} 非租户套餐门控描述符，
 * 并保持管理/心跳接口与匿名公开更新/擦除通道受 {@code Same-Token} 与登录/防伪双层防线约束。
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
                "ateng.solid.ext.desktop.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_desktop_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtDesktopEnabledIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("开启 ext-desktop 时 Cloud 系统壳应当导出 desktop 描述符、初始化双表与 12 条菜单并受 Same-Token 防护")
    void shouldExposeExtDesktopDescriptorAndProtectedEndpointsInCloudSystem() throws Exception {
        // 1. 校验 Dubbo 扩展描述符导出（非登录前暴露、非租户套餐门控、双模式可用）与 Flyway 280 注册
        RemoteExtensionDubboFacade extensionFacade = applicationContext.getBean(RemoteExtensionDubboFacade.class);
        List<ExtensionDescriptorDTO> systemExtensions = extensionFacade.listSystemExtensions();
        assertThat(systemExtensions)
                .anySatisfy(descriptor -> {
                    assertThat(descriptor.getExtensionId()).isEqualTo("desktop");
                    assertThat(descriptor.isExposeBeforeLogin()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isFalse();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                });
        assertThat(applicationContext.getBeansOfType(FlywayModuleRegistration.class))
                .containsKey("extDesktopFlywayRegistration");

        // 2. 校验 Flyway 280 独占双表与 68000~68204 菜单种子（含版本发布 platform_only=1 与终端治理 platform_only=0）
        Integer releaseCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_desktop_release", Integer.class);
        Integer deviceCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_desktop_device", Integer.class);
        assertThat(releaseCount).isZero();
        assertThat(deviceCount).isZero();

        Integer totalSeedMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 68000 AND 68204",
                Integer.class
        );
        Integer platformOnlyMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 68100 AND 68105 AND platform_only = 1",
                Integer.class
        );
        Integer tenantDeviceMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 68200 AND 68204 AND platform_only = 0",
                Integer.class
        );
        assertThat(totalSeedMenuCount).isEqualTo(12);
        assertThat(platformOnlyMenuCount).isEqualTo(6);
        assertThat(tenantDeviceMenuCount).isEqualTo(5);

        // 3. 无 SA-SAME-TOKEN 拒绝穿透（含管理端与公开匿名端点）
        mockMvc.perform(get("/admin/ext/desktop/releases/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/admin/ext/desktop/devices/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 4. 仅携带 SA-SAME-TOKEN：管理端点返回 401；公开更新与防伪擦除端点放行匿名访问
        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/ext/desktop/releases/page")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mockMvc.perform(get("/admin/ext/desktop/devices/page")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0/policy")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.updateType").value("UP_TO_DATE"))
                .andExpect(jsonPath("$.data.forceUpdate").value(false));
        mockMvc.perform(post("/public/ext/desktop/devices/wipe-check")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(129012));

        // 5. 携带 SA-SAME-TOKEN 与平台超级管理员令牌可正常访问版本发布、终端分页与本人终端接口
        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        String adminToken = mintSuperAdminToken(superAdminId);
        try {
            mockMvc.perform(get("/admin/ext/desktop/releases/page")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/desktop/devices/page")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/desktop/devices/my")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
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
