package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.job.local.tenant.TenantProvider;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteTenantDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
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
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 {@code ateng-solid-cloud-system} 开启 {@code ateng.solid.ext.job-local.enabled=true} 后，
 * 对称装配 {@code ext-job-local} 模块、初始化 {@code ext_job}/{@code ext_job_log} 与 {@code platform_only=1}
 * 菜单种子 {@code 53000~53006}、通过 {@link RemoteExtensionDubboFacade} 导出 {@code "job-local"} 描述符、
 * 保持 {@link TenantProvider} 与 {@link RemoteTenantDubboFacade#listAvailableTenantIds()} 多租户迭代一致性，
 * 并受 {@code Same-Token} + 平台登录态双重防线防护。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.solid.ext.job-local.enabled=true",
                "ateng.solid.ext.job-local.demo-handler-enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_job_local_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtJobLocalEnabledIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("开启 ext-job-local 时 Cloud 系统壳应当导出 job-local、保持多租户发现一致并受 Same-Token 防护")
    void shouldExposeExtJobLocalAndProtectedEndpointsInCloudSystem() throws Exception {
        RemoteExtensionDubboFacade extensionFacade = applicationContext.getBean(RemoteExtensionDubboFacade.class);
        List<ExtensionDescriptorDTO> systemExtensions = extensionFacade.listSystemExtensions();
        assertThat(systemExtensions)
                .anySatisfy(descriptor -> {
                    assertThat(descriptor.getExtensionId()).isEqualTo("job-local");
                    assertThat(descriptor.isExposeBeforeLogin()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isFalse();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                });

        TenantProvider tenantProvider = applicationContext.getBean(TenantProvider.class);
        RemoteTenantDubboFacade tenantFacade = applicationContext.getBean(RemoteTenantDubboFacade.class);
        List<String> expectedTenantIds = tenantFacade.listAvailableTenantIds().stream()
                .map(String::valueOf)
                .toList();
        assertThat(tenantProvider.getTenantIds())
                .containsExactlyElementsOf(expectedTenantIds)
                .contains(SolidConstants.PLATFORM_TENANT_ID_STR);

        Integer seedMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 53000 AND 53006 AND platform_only = 1",
                Integer.class
        );
        assertThat(seedMenuCount).isEqualTo(7);

        Integer cleanupJobCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ext_job WHERE job_name = 'extJobLocalLogCleanupJob' AND deleted = 0",
                Integer.class
        );
        assertThat(cleanupJobCount).isEqualTo(1);

        Integer logCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_job_log", Integer.class);
        assertThat(logCount).isNotNull();

        // 无 SA-SAME-TOKEN 拒绝穿透
        mockMvc.perform(get("/admin/ext/job-local/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 仅携带 SA-SAME-TOKEN 但未登录返回 401
        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/ext/job-local/page")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        String adminToken = mintSuperAdminToken(superAdminId);
        try {
            mockMvc.perform(get("/admin/ext/job-local/page")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            MvcResult handlersRes = mockMvc.perform(get("/admin/ext/job-local/handlers")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode handlersData = objectMapper.readTree(
                    handlersRes.getResponse().getContentAsString(StandardCharsets.UTF_8)
            ).path("data");
            assertThat(handlersData)
                    .anySatisfy(item -> assertThat(item.path("handlerCode").asText())
                            .isEqualTo("solidDemoEchoHandler"));

            mockMvc.perform(get("/admin/ext/job-local/cluster-status")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.clusterLockType").isString())
                    .andExpect(jsonPath("$.data.workerMode").isString())
                    .andExpect(jsonPath("$.data.zone").isNotEmpty())
                    .andExpect(jsonPath("$.data.registeredJobCount").isNumber());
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
