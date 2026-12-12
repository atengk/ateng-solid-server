package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.web.sign.signer.HmacSha256Signer;
import io.github.atengk.boot.web.sign.util.SignCanonicalUtil;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.open.platform.web.OpenPlatformAuthFilter;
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
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 {@code ateng-solid-cloud-system} 开启 {@code ateng.solid.ext.open-platform.enabled=true} 后，
 * 对称装配 {@code ext-open-platform}、通过 {@link RemoteExtensionDubboFacade} 导出 {@code "open-platform"} 描述符、
 * 受 {@code Same-Token} + 管理端权限防护并打通携带内部同源凭证的 {@code /open/v1/ping} 入站链路。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=false",
                "ateng.boot.mybatis-plus.tenant.enabled=false",
                "ateng.solid.ext.open-platform.enabled=true",
                "ateng.boot.webhook.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_open_platform_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtOpenPlatformEnabledIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final HmacSha256Signer HMAC_SIGNER = new HmacSha256Signer();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("开启 ext-open-platform 时 Cloud 系统壳应导出受套餐门禁描述符并同源防线打通 /open/v1/ping")
    void shouldExposeOpenPlatformDescriptorAndEndToEndInboundPipelineInCloudSystem() throws Exception {
        RemoteExtensionDubboFacade extensionFacade = applicationContext.getBean(RemoteExtensionDubboFacade.class);
        List<ExtensionDescriptorDTO> systemExtensions = extensionFacade.listSystemExtensions();
        assertThat(systemExtensions)
                .anySatisfy(descriptor -> {
                    assertThat(descriptor.getExtensionId()).isEqualTo("open-platform");
                    assertThat(descriptor.isExposeBeforeLogin()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isTrue();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                });

        Integer seedMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 55000 AND 55007 AND platform_only = 0",
                Integer.class
        );
        assertThat(seedMenuCount).isEqualTo(8);

        // 无 SA-SAME-TOKEN 拒绝穿透管理端和开放入口
        mockMvc.perform(get("/admin/ext/open-platform/scopes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/open/v1/ping"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 仅带 SA-SAME-TOKEN 访问管理端未登录返回 401
        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/ext/open-platform/scopes").header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        String adminToken = mintSuperAdminToken(superAdminId);
        try {
            mockMvc.perform(get("/admin/ext/open-platform/scopes")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].scope").value("open:ping:read"));

            MvcResult createRes = mockMvc.perform(post("/admin/ext/open-platform/apps")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "appName", "Cloud 系统应用",
                                    "scopes", List.of("open:ping:read")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode created = objectMapper.readTree(
                    createRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
            String appKey = created.path("appKey").asText();
            String appSecret = created.path("appSecret").asText();

            String ts = String.valueOf(Instant.now().getEpochSecond());
            String nonce = "cloud_ping_1";
            String canonical = SignCanonicalUtil.buildRequestCanonicalString(
                    "GET", "/open/v1/ping", ts, nonce, Map.of(), DigestUtil.sha256Hex("")
            );
            String signature = HMAC_SIGNER.sign(canonical, appSecret);

            mockMvc.perform(get("/open/v1/ping")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(OpenPlatformAuthFilter.HEADER_APP_KEY, appKey)
                            .header(OpenPlatformAuthFilter.HEADER_TIMESTAMP, ts)
                            .header(OpenPlatformAuthFilter.HEADER_NONCE, nonce)
                            .header(OpenPlatformAuthFilter.HEADER_SIGNATURE, signature))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.appKey").value(appKey))
                    .andExpect(jsonPath("$.data.tenantId").value("0"));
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
