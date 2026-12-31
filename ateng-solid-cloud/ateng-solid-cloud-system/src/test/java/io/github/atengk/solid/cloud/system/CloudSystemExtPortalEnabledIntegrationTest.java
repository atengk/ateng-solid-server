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
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 {@code ateng-solid-cloud-system} 开启 {@code ateng.solid.ext.portal.enabled=true} 后，
 * 对称装配 {@code ext-portal} 全量组件、执行 Flyway {@code 300} 12 张行级租户表与 37 条菜单种子迁移、
 * 通过 {@link RemoteExtensionDubboFacade} 导出受租户套餐门控的 {@code "portal"} 描述符，
 * 并保持管理端与公开匿名端点的 {@code Same-Token} 零信任内网防线、{@code ETag}/{@code 304} 协商与超管治理正常运作。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.boot.mybatis-plus.crypto.secret-key=0123456789abcdef0123456789abcdef",
                "ateng.solid.ext.portal.enabled=true",
                "ateng.solid.ext.portal.allow-site-code-fallback=true",
                "ateng.solid.ext.portal.allow-local-test-domains=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_portal_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtPortalEnabledIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    private static final List<String> PORTAL_TABLES = List.of(
            "ext_portal_site",
            "ext_portal_site_i18n",
            "ext_portal_site_domain",
            "ext_portal_nav",
            "ext_portal_page_block",
            "ext_portal_page_block_i18n",
            "ext_portal_category",
            "ext_portal_entry",
            "ext_portal_entry_i18n",
            "ext_portal_download",
            "ext_portal_lead",
            "ext_portal_lead_log"
    );

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("开启 ext-portal 时 Cloud 系统壳应当导出 portal 套餐门控描述符、初始化 12 表与 37 菜单并受 Same-Token 防护")
    void shouldExposeExtPortalDescriptorAndProtectedEndpointsInCloudSystem() throws Exception {
        // 1. 校验 Dubbo 扩展描述符导出（非登录前暴露、受租户套餐门控、双模式可用）与 Flyway 300 迁移注册
        RemoteExtensionDubboFacade extensionFacade = applicationContext.getBean(RemoteExtensionDubboFacade.class);
        List<ExtensionDescriptorDTO> systemExtensions = extensionFacade.listSystemExtensions();
        assertThat(systemExtensions)
                .anySatisfy(descriptor -> {
                    assertThat(descriptor.getExtensionId()).isEqualTo("portal");
                    assertThat(descriptor.isExposeBeforeLogin()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isTrue();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                });

        assertThat(applicationContext.getBeansOfType(FlywayModuleRegistration.class))
                .containsKey("extPortalFlywayRegistration");
        FlywayModuleRegistration registration = applicationContext.getBean(
                "extPortalFlywayRegistration", FlywayModuleRegistration.class);
        assertThat(registration.getOrder()).isEqualTo(300);

        assertThat(applicationContext.containsBean("extPortalProdFailFastGuard")).isTrue();
        assertThat(applicationContext.containsBean("portalSiteResolver")).isTrue();
        assertThat(applicationContext.containsBean("portalPublicBootstrapController")).isTrue();
        assertThat(applicationContext.containsBean("portalLeadPublicController")).isTrue();
        assertThat(applicationContext.containsBean("portalSiteAdminController")).isTrue();

        // 2. 校验 12 张独占行级租户表、平台默认站点种子及 70000~70605 共 37 条非平台独占菜单种子
        for (String table : PORTAL_TABLES) {
            Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
            assertThat(count).as("门户表 %s 应当存在并可查询", table).isNotNull();
        }
        Integer defaultSiteCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ext_portal_site WHERE tenant_id = 0 AND site_code = '000000'",
                Integer.class
        );
        assertThat(defaultSiteCount).isEqualTo(1);

        Integer totalSeedMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 70000 AND 70605 AND platform_only = 0",
                Integer.class
        );
        assertThat(totalSeedMenuCount).isEqualTo(37);

        // 3. 无 SA-SAME-TOKEN 拒绝穿透（含管理端与公开匿名端点）
        mockMvc.perform(get("/admin/ext/portal/site"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/portal/bootstrap").param("siteCode", "000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/portal/captcha").param("siteCode", "000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 4. 仅携带 SA-SAME-TOKEN：管理端点返回 401；公开引导端点放行匿名访问并支持强 ETag / 304 协商
        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/ext/portal/site")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        MvcResult bootstrapResult = mockMvc.perform(get("/portal/bootstrap")
                        .param("siteCode", "000000")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.ETAG))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.siteCode").value("000000"))
                .andReturn();

        String etag = bootstrapResult.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).isNotBlank();
        mockMvc.perform(get("/portal/bootstrap")
                        .param("siteCode", "000000")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isNotModified())
                .andExpect(header().string(HttpHeaders.ETAG, etag));

        // 5. 携带 SA-SAME-TOKEN 与平台超级管理员令牌可正常访问门户后台站点治理接口
        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        String adminToken = mintSuperAdminToken(superAdminId);
        try {
            mockMvc.perform(get("/admin/ext/portal/site")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.siteCode").value("000000"));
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
