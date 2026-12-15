package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.ext.auditdiff.autoconfigure.ExtAuditDiffAutoConfiguration;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 {@code ateng-solid-cloud-system} 开启 {@code ateng.solid.ext.audit-diff.enabled=true} 后，
 * 对称装配 {@code ext-audit-diff}（Flyway 顺位 {@code 200}、零 {@code TenantIgnoreTableProvider} 注册）、
 * 导出 {@code "audit-diff"} 描述符并受 {@code Same-Token} 与权限保护开放只读四端点。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=false",
                "ateng.boot.mybatis-plus.tenant.enabled=false",
                "ateng.solid.ext.audit-diff.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_audit_diff_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtAuditDiffEnabledIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("开启 ext-audit-diff 时 Cloud 系统壳应按 200 顺位建表写种子并受 Same-Token 防护开放只读 API")
    void shouldAssembleAuditDiffDescriptorFlyway200AndSecuredEndpointsInCloudSystem() throws Exception {
        RemoteExtensionDubboFacade extensionFacade = applicationContext.getBean(RemoteExtensionDubboFacade.class);
        List<ExtensionDescriptorDTO> systemExtensions = extensionFacade.listSystemExtensions();
        assertThat(systemExtensions)
                .anySatisfy(descriptor -> {
                    assertThat(descriptor.getExtensionId()).isEqualTo("audit-diff");
                    assertThat(descriptor.isExposeBeforeLogin()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isTrue();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                });

        FlywayModuleRegistration registration = applicationContext.getBeansOfType(FlywayModuleRegistration.class)
                .get("extAuditDiffFlywayRegistration");
        assertThat(registration).isNotNull();
        assertThat(registration.getOrder()).isEqualTo(ExtAuditDiffAutoConfiguration.AUDIT_DIFF_FLYWAY_ORDER);
        assertThat(registration.getOrder()).isEqualTo(200);

        assertThat(applicationContext.getBean(AuditDiffService.class).isEnabled()).isTrue();
        assertThat(applicationContext.containsBean("auditDiffTemplate")).isTrue();

        Set<String> ignoredTables = new HashSet<>();
        for (TenantIgnoreTableProvider provider : applicationContext.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
            ignoredTables.addAll(provider.getIgnoreTables());
        }
        assertThat(ignoredTables).doesNotContain("ext_audit_diff");

        Integer seedMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 60000 AND 60001 AND platform_only = 0",
                Integer.class
        );
        assertThat(seedMenuCount).isEqualTo(2);

        // 无 SA-SAME-TOKEN 阻断绕过网关直连
        mockMvc.perform(get("/admin/ext/audit-diff/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 仅带 SA-SAME-TOKEN 未登录返回 401
        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/ext/audit-diff/page").header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        String adminToken = mintSuperAdminToken(superAdminId);
        try {
            mockMvc.perform(get("/admin/ext/audit-diff/page")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/audit-diff/biz-types")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(10));

            mockMvc.perform(get("/admin/ext/audit-diff/by-trace")
                            .param("traceId", "cloud:trace:0")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.totalCount").value(0));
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
