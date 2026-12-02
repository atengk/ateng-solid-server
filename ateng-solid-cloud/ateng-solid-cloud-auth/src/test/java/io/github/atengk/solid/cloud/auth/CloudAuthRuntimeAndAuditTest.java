package io.github.atengk.solid.cloud.auth;

import cn.dev33.satoken.same.SaSameUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.satoken.cache.UserRolePermissionLoader;
import io.github.atengk.boot.satoken.spi.TenantHeaderSwitchValidator;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.web.audit.OperateLogStorageProvider;
import io.github.atengk.cloud.dubbo.properties.AtengDubboProperties;
import io.github.atengk.solid.auth.service.ExtensionCatalogProvider;
import io.github.atengk.solid.cloud.auth.event.CloudDomainEventPublisher;
import io.github.atengk.solid.cloud.auth.extension.CloudExtensionCatalogProvider;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.enums.LogStatusEnum;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.LoginAuditEvent;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.security.SolidOperateLogStorageProvider;
import io.github.atengk.solid.security.SolidUserRolePermissionLoader;
import io.github.atengk.solid.security.TenantHeaderSwitchValidatorImpl;
import io.github.atengk.solid.system.api.command.LoginAuditCommand;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;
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
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ateng-solid-cloud-auth} 离线全上下文集成与守卫测试：
 * 验证绝对零数据源装配、共享安全护栏自动接管、{@code B27 SameTokenGlobalFilter} 防穿透与去库 {@code readiness}、
 * 零 MQ 登录/登出及个人中心/踢人异步审计闭环与远程故障隔离，以及五档 YAML 配置基线。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@SpringBootTest(
        classes = SolidCloudAuthApplication.class,
        properties = {
                "ateng.solid.cloud.dubbo.consumer-enabled=false",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(CloudAuthRuntimeAndAuditTest.MockRemoteServicesConfiguration.class)
class CloudAuthRuntimeAndAuditTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String DATA_SOURCE_CLASS_NAME = "javax.sql.DataSource";
    private static final long PLATFORM_USER_ID = 1L;
    private static final String DEMO_USERNAME = "superadmin";
    private static final String DEMO_PASSWORD = "Ateng@Login1";
    private static final int ASYNC_VERIFY_TIMEOUT_MS = 3000;

    private static final String ENCODED_DEMO_PASSWORD = PasswordUtil.hash(DEMO_PASSWORD);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private ApplicationContext applicationContext;
    @Autowired
    private DomainEventPublisher domainEventPublisher;
    @Autowired
    private UserRolePermissionLoader userRolePermissionLoader;
    @Autowired
    private TenantHeaderSwitchValidator tenantHeaderSwitchValidator;
    @Autowired
    private OperateLogStorageProvider operateLogStorageProvider;
    @Autowired
    private AtengDubboProperties atengDubboProperties;
    @Autowired
    private ExtensionCatalogProvider extensionCatalogProvider;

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

        @Bean
        SolidExtensionDescriptor authLocalBeforeLoginDescriptor() {
            return new SolidExtensionDescriptor() {
                @Override
                public String getExtensionId() {
                    return "auth-demo";
                }

                @Override
                public boolean exposeBeforeLogin() {
                    return true;
                }

                @Override
                public Map<String, Object> getBeforeLoginMetadata() {
                    return Map.of("channels", List.of("sms"));
                }
            };
        }
    }

    @Autowired
    private RemoteUserService remoteUserService;
    @Autowired
    private RemoteTenantService remoteTenantService;
    @Autowired
    private RemotePermissionService remotePermissionService;
    @Autowired
    private RemoteAuditLogService remoteAuditLogService;
    @Autowired
    private RemoteExtensionService remoteExtensionService;

    private final List<String> mintedTokens = new ArrayList<>();

    @BeforeEach
    void stubRemoteContracts() {
        TenantAuthDTO platformTenant = TenantAuthDTO.builder()
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .tenantCode(SolidConstants.PLATFORM_TENANT_CODE)
                .tenantName("平台租户")
                .status(CommonStatusEnum.NORMAL.getCode())
                .build();
        when(remoteTenantService.getTenantByCode(SolidConstants.PLATFORM_TENANT_CODE)).thenReturn(platformTenant);
        when(remoteTenantService.getTenantById(SolidConstants.PLATFORM_TENANT_ID)).thenReturn(platformTenant);
        when(remoteTenantService.isTenantAvailable(SolidConstants.PLATFORM_TENANT_ID)).thenReturn(true);

        AdminAuthUserDTO authUser = AdminAuthUserDTO.builder()
                .userId(PLATFORM_USER_ID)
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .username(DEMO_USERNAME)
                .nickname("超级管理员")
                .passwordHash(ENCODED_DEMO_PASSWORD)
                .status(CommonStatusEnum.NORMAL.getCode())
                .pwdUpdateTime(LocalDateTime.of(2026, 11, 29, 8, 0, 0))
                .build();
        when(remoteUserService.getAuthUserByUsername(SolidConstants.PLATFORM_TENANT_ID, DEMO_USERNAME))
                .thenReturn(authUser);
        when(remoteUserService.getAdminProfile(SolidConstants.PLATFORM_TENANT_ID, PLATFORM_USER_ID))
                .thenReturn(AdminProfileDTO.builder()
                        .userId(PLATFORM_USER_ID)
                        .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                        .tenantName("平台租户")
                        .username(DEMO_USERNAME)
                        .nickname("超级管理员")
                        .pwdUpdateTime(LocalDateTime.of(2026, 11, 29, 8, 0, 0))
                        .build());

        when(remotePermissionService.getRoleKeysByUserId(SolidConstants.PLATFORM_TENANT_ID, PLATFORM_USER_ID))
                .thenReturn(List.of(SolidConstants.SUPER_ADMIN_ROLE));
        when(remotePermissionService.getPermissionsByRoleKey(
                SolidConstants.PLATFORM_TENANT_ID, SolidConstants.SUPER_ADMIN_ROLE))
                .thenReturn(List.of("*:*:*"));
        when(remotePermissionService.getDirectPermissionsByUserId(
                SolidConstants.PLATFORM_TENANT_ID, PLATFORM_USER_ID))
                .thenReturn(Collections.emptyList());
        when(remoteExtensionService.listSystemExtensions()).thenReturn(Collections.emptyList());
        when(remoteExtensionService.resolveTenantGrantedExtensions(any(), any())).thenReturn(Collections.emptyList());
    }

    @AfterEach
    void cleanUpSessionsAndContexts() {
        try {
            for (String token : mintedTokens) {
                try {
                    LoginHelper.logoutByTokenValue(SolidConstants.ADMIN_LOGIN_TYPE, token);
                } catch (RuntimeException ignored) {
                    // 单条测试令牌注销失败不阻断其余会话与上下文清理
                }
            }
        } finally {
            mintedTokens.clear();
            TenantContextHolder.clear();
            UserContextHolder.clear();
            MDC.clear();
            RequestContextHolder.resetRequestAttributes();
            if (extensionCatalogProvider instanceof CloudExtensionCatalogProvider cloudProvider) {
                cloudProvider.evictRemoteCache();
            }
            reset(remoteUserService, remoteTenantService, remotePermissionService,
                    remoteAuditLogService, remoteExtensionService);
        }
    }

    @Test
    @DisplayName("应当装配无数据库/无持久层上下文、共享安全护栏 SPI 与 @Primary 跨服事件发布器")
    void shouldWireSharedSecurityGuardrailsWithoutDataSourceBeans() throws ClassNotFoundException {
        assertThat(domainEventPublisher).isInstanceOf(CloudDomainEventPublisher.class);
        assertThat(extensionCatalogProvider).isInstanceOf(CloudExtensionCatalogProvider.class);
        assertThat(userRolePermissionLoader).isInstanceOf(SolidUserRolePermissionLoader.class);
        assertThat(tenantHeaderSwitchValidator).isInstanceOf(TenantHeaderSwitchValidatorImpl.class);
        assertThat(operateLogStorageProvider).isInstanceOf(SolidOperateLogStorageProvider.class);
        assertThat(atengDubboProperties.getException().isTranslateConsumerRpcException()).isTrue();

        Class<?> dataSourceType = Class.forName(DATA_SOURCE_CLASS_NAME);
        assertThat(applicationContext.getBeanNamesForType(dataSourceType)).isEmpty();
    }

    @Test
    @DisplayName("应当开启全局 HTTP Same-Token 防穿透并放行去库 readiness 控制面探针")
    void shouldEnforceSameTokenAndExposeDatasourceFreeReadiness() throws Exception {
        mockMvc.perform(get("/admin/auth/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(get("/admin/auth/captcha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/auth/captcha")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/auth/info")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.readinessState.status").value("UP"))
                .andExpect(jsonPath("$.components.dynamicDatasource").doesNotExist());
    }

    @Test
    @DisplayName("登录与注销应当异步投递 LOGIN/LOGOUT 审计至远程服务，并在远程超时异常时仅记日志不阻断主流程")
    void shouldBridgeLoginLogoutAuditsAsynchronouslyAndIsolateRemoteFailures() throws Exception {
        String sameToken = SaSameUtil.getToken();
        String token = loginViaMockMvc(sameToken);

        mockMvc.perform(get("/admin/auth/info")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.username").value(DEMO_USERNAME));

        mockMvc.perform(post("/admin/auth/logout")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        ArgumentCaptor<LoginAuditCommand> loginCaptor = ArgumentCaptor.forClass(LoginAuditCommand.class);
        verify(remoteAuditLogService, timeout(ASYNC_VERIFY_TIMEOUT_MS).times(2))
                .recordLoginAudit(loginCaptor.capture());
        assertThat(loginCaptor.getAllValues())
                .extracting(LoginAuditCommand::getAction)
                .containsExactlyInAnyOrder(LoginAuditEvent.ACTION_LOGIN, LoginAuditEvent.ACTION_LOGOUT);

        doThrow(new RuntimeException("simulated dubbo timeout"))
                .when(remoteAuditLogService).recordLoginAudit(any());

        String degradedToken = loginViaMockMvc(sameToken);
        mockMvc.perform(post("/admin/auth/logout")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, degradedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        verify(remoteAuditLogService, timeout(ASYNC_VERIFY_TIMEOUT_MS).times(4))
                .recordLoginAudit(any());
    }

    @Test
    @DisplayName("个人中心更新与在线会话强退 @OperateLog 应当经 SolidOperateLogStorageProvider 投递远程审计并隔离故障")
    void shouldForwardOperateLogToRemoteAuditServiceAndIsolateFailures() throws Exception {
        String sameToken = SaSameUtil.getToken();
        String operatorToken = loginViaMockMvc(sameToken);
        loginViaMockMvc(sameToken);

        mockMvc.perform(put("/admin/auth/profile")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "系统管理员",
                                "gender", "1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String victimSessionHandle = findVictimSessionHandle(sameToken, operatorToken);
        mockMvc.perform(delete("/admin/auth/online/{sessionId}", victimSessionHandle)
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        ArgumentCaptor<OperateAuditCommand> operateCaptor = ArgumentCaptor.forClass(OperateAuditCommand.class);
        verify(remoteAuditLogService, timeout(ASYNC_VERIFY_TIMEOUT_MS).times(2))
                .recordOperateLog(operateCaptor.capture());
        assertThat(operateCaptor.getAllValues())
                .allSatisfy(cmd -> assertThat(cmd.getEventId()).isNotBlank())
                .extracting(OperateAuditCommand::getModule)
                .containsExactlyInAnyOrder("个人中心", "在线会话");

        doThrow(new RuntimeException("simulated remote operate log failure"))
                .when(remoteAuditLogService).recordOperateLog(any());
        mockMvc.perform(put("/admin/auth/profile")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "管理员二号",
                                "gender", "1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        verify(remoteAuditLogService, timeout(ASYNC_VERIFY_TIMEOUT_MS).atLeast(3))
                .recordOperateLog(any());
        verify(remoteAuditLogService, timeout(ASYNC_VERIFY_TIMEOUT_MS).times(2))
                .recordLoginAudit(any());
        verify(remoteUserService, atLeastOnce())
                .updatePersonalProfile(eq(SolidConstants.PLATFORM_TENANT_ID), eq(PLATFORM_USER_ID), any());
    }

    @Test
    @DisplayName("Cloud 态 login-config 应当零跨服调用，/info 聚合系统扩展并支持 TTL 缓存与 Fail-Open 降级恢复")
    void shouldAvoidCrossShellRpcOnLoginConfigAndSupportFailOpenUnionOnAdminInfo() throws Exception {
        String sameToken = SaSameUtil.getToken();

        // 1. login-config 仅返回本壳登录扩展，绝不触发 RemoteExtensionService 跨服 RPC
        mockMvc.perform(get("/admin/auth/login-config")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.tenantEnabled").value(true))
                .andExpect(jsonPath("$.data.enabledGrantTypes[0]").value("password"))
                .andExpect(jsonPath("$.data.loginExtensions[0].id").value("auth-demo"))
                .andExpect(jsonPath("$.data.loginExtensions[0].metadata.channels[0]").value("sms"));
        verifyNoInteractions(remoteExtensionService);

        String token = loginViaMockMvc(sameToken);

        // 2. 系统壳不可达时 Fail-Open 返回本壳集合且不缓存失败状态；恢复后立即可见远端聚合结果并剔除 monolithOnly 扩展
        when(remoteExtensionService.listSystemExtensions())
                .thenThrow(new RuntimeException("simulated system shell offline"));
        mockMvc.perform(get("/admin/auth/info")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enabledExtensions[0]").value("auth-demo"))
                .andExpect(jsonPath("$.data.enabledExtensions[1]").doesNotExist());

        reset(remoteExtensionService);
        when(remoteExtensionService.listSystemExtensions()).thenReturn(List.of(
                ExtensionDescriptorDTO.builder().extensionId("file").build(),
                ExtensionDescriptorDTO.builder().extensionId("notice").tenantPackageGated(true).build(),
                ExtensionDescriptorDTO.builder().extensionId("openapi").monolithOnlyForFrontend(true).build()
        ));

        // 连续两次请求 /info：成功结果命中短 TTL 缓存，仅发起 1 次远端 listSystemExtensions 调用
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(get("/admin/auth/info")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledExtensions[0]").value("auth-demo"))
                    .andExpect(jsonPath("$.data.enabledExtensions[1]").value("file"))
                    .andExpect(jsonPath("$.data.enabledExtensions[2]").value("notice"))
                    .andExpect(jsonPath("$.data.enabledExtensions[3]").doesNotExist());
        }
        verify(remoteExtensionService, times(1)).listSystemExtensions();
    }

    @Test
    @DisplayName("五档 YAML 配置应当对齐端口、去库探针、20s 停机预算、CORS 关闭、Same-Token 与 Fail-Fast 基线")
    void shouldMatchFiveProfileYamlBaselineAndShutdownBudget() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        assertBaseYaml(loadSingleYaml(loader, "base", "application.yml"));
        assertDevYaml(loadSingleYaml(loader, "dev", "application-dev.yml"));
        assertProdYaml(loadSingleYaml(loader, "prod", "application-prod.yml"));
        assertTestAndExampleYaml(
                loadSingleYaml(loader, "test", "application-test.yml"),
                loadSingleYaml(loader, "example", "application-local.example.yml")
        );
    }

    private String loginViaMockMvc(String sameToken) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/auth/login")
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
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        String tokenValue = root.path("data").path("tokenValue").asText();
        assertThat(tokenValue).isNotBlank();
        mintedTokens.add(tokenValue);
        return tokenValue;
    }

    private String findVictimSessionHandle(String sameToken, String operatorToken) throws Exception {
        MvcResult pageResult = mockMvc.perform(get("/admin/auth/online/page")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header(ADMIN_TOKEN_HEADER, operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode records = objectMapper.readTree(pageResult.getResponse().getContentAsString())
                .path("data")
                .path("records");
        assertThat(records.isArray()).isTrue();
        for (JsonNode record : records) {
            if (!record.path("currentSession").asBoolean(false)) {
                String sessionId = record.path("sessionId").asText();
                assertThat(sessionId).isNotBlank();
                return sessionId;
            }
        }
        throw new AssertionError("未找到可强退的非当前测试在线会话");
    }

    private static PropertySource<?> loadSingleYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static void assertBaseYaml(PropertySource<?> base) {
        assertThat(base.getProperty("spring.config.import")).isNull();
        assertThat(base.getProperty("spring.application.name")).isEqualTo("ateng-solid-cloud-auth");
        assertThat(base.getProperty("server.port")).isEqualTo("${SOLID_AUTH_PORT:28101}");
        assertThat(base.getProperty("spring.datasource.url")).isNull();
        assertThat(base.getProperty("spring.flyway.enabled")).isNull();
        assertThat(base.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("25s");
        assertThat(base.getProperty("ateng.cloud.nacos.drain-timeout")).isEqualTo("5s");
        assertThat(base.getProperty("ateng.boot.web.shutdown.drain-timeout")).isEqualTo("5s");
        assertThat(base.getProperty("ateng.cloud.dubbo.application.shut-wait")).isEqualTo("10s");
        assertThat(base.getProperty("ateng.boot.async.await-termination")).isEqualTo("15s");
        assertThat(base.getProperty("ateng.boot.async.pools.password-hash.await-termination")).isEqualTo("15s");
        assertThat(base.getProperty("dubbo.application.qos-enable")).isEqualTo(false);
        assertThat(base.getProperty("dubbo.application.register-mode")).isEqualTo("interface");
        assertThat(base.getProperty("dubbo.registry.group")).isEqualTo("${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(base.getProperty("dubbo.registry.register-mode")).isEqualTo("interface");
        assertThat(base.getProperty("dubbo.registry.username")).isEqualTo("${SOLID_NACOS_USERNAME:}");
        assertThat(base.getProperty("dubbo.registry.password")).isEqualTo("${SOLID_NACOS_PASSWORD:}");
        assertThat(base.getProperty("dubbo.registry.parameters.username")).isNull();
        assertThat(base.getProperty("dubbo.registry.parameters.password")).isNull();
        assertThat(base.getProperty("dubbo.registry.use-as-config-center")).isEqualTo(false);
        assertThat(base.getProperty("dubbo.registry.use-as-metadata-center")).isEqualTo(false);
        assertThat(base.getProperty("dubbo.consumer.check")).isEqualTo(false);
        assertThat(base.getProperty("ateng.cloud.dubbo.retries")).isEqualTo(0);
        assertThat(base.getProperty("ateng.cloud.dubbo.timeout")).isEqualTo("5000ms");
        assertThat(base.getProperty("ateng.cloud.dubbo.exception.translate-consumer-rpc-exception")).isEqualTo(true);
        assertThat(base.getProperty("ateng.cloud.dubbo.same-token.enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.boot.web.cors.enabled")).isEqualTo(false);
        assertThat(base.getProperty("ateng.boot.satoken.super-admin-roles[0]"))
                .isEqualTo(SolidConstants.SUPER_ADMIN_ROLE);
        assertThat(base.getProperty("ateng.boot.satoken.super-admin-roles[1]")).isNull();
        assertThat(base.getProperty("ateng.boot.satoken.same-token.enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.boot.satoken.same-token.global-check"))
                .isEqualTo("${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[0]"))
                .isEqualTo("health");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[1]"))
                .isEqualTo("info");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[2]"))
                .isEqualTo("prometheus");
        assertThat(base.getProperty("ateng.boot.observability.security.whitelisted-endpoints[3]")).isNull();
        assertThat(base.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,redis");
    }

    private static void assertDevYaml(PropertySource<?> dev) {
        assertThat(dev.getProperty("spring.config.import[0]"))
                .isEqualTo("optional:file:./ateng-solid-cloud/application-cloud-local.yml");
        assertThat(dev.getProperty("spring.config.import[1]"))
                .isEqualTo("optional:file:../application-cloud-local.yml");
        assertThat(dev.getProperty("spring.config.import[2]"))
                .isEqualTo("optional:classpath:application-local.yml");
        assertThat(dev.getProperty("spring.config.import[3]"))
                .isEqualTo("optional:nacos:ateng-solid-common.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(dev.getProperty("spring.config.import[4]"))
                .isEqualTo("optional:nacos:${spring.application.name}.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(dev.getProperty("ateng.boot.web.cors.enabled")).isEqualTo(false);
        assertThat(dev.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("health,info,prometheus,nacosService");
    }

    private static void assertProdYaml(PropertySource<?> prod) {
        assertThat(prod.getProperty("spring.cloud.nacos.server-addr")).isEqualTo("${SOLID_NACOS_SERVER}");
        assertThat(prod.getProperty("spring.datasource.url")).isNull();
        assertThat(prod.getProperty("spring.datasource.username")).isNull();
        assertThat(prod.getProperty("ateng.boot.storage.s3.endpoint")).isNull();
        assertThat(prod.getProperty("spring.data.redis.host")).isEqualTo("${SOLID_REDIS_HOST}");
        assertThat(prod.getProperty("spring.data.redis.password")).isEqualTo("${SOLID_REDIS_PASSWORD}");
        assertThat(prod.getProperty("ateng.solid.auth.session-handle-secret"))
                .isEqualTo("${SOLID_AUTH_SESSION_HANDLE_SECRET}");
        assertThat(prod.getProperty("ateng.boot.satoken.token.active-timeout"))
                .isEqualTo("${SOLID_SATOKEN_ACTIVE_TIMEOUT:30m}");
        assertThat(prod.getProperty("ateng.cloud.nacos.network.fail-on-loopback"))
                .isEqualTo("${SOLID_NACOS_FAIL_ON_LOOPBACK:true}");
        assertThat(prod.getProperty("management.server.port")).isEqualTo("${SOLID_AUTH_MANAGEMENT_PORT:29101}");
        assertThat(prod.getProperty("management.server.address")).isEqualTo("${SOLID_MANAGEMENT_ADDRESS:127.0.0.1}");
        assertThat(prod.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("${SOLID_ACTUATOR_EXPOSURE_INCLUDE:health,info,prometheus,preStop,nacosService}");
        assertThat(prod.getProperty("management.endpoint.health.show-details"))
                .isEqualTo("${SOLID_ACTUATOR_SHOW_DETAILS:never}");
        assertThat(prod.getProperty("ateng.boot.observability.security.stealth-mode")).isEqualTo(true);
        assertThat(prod.getProperty("ateng.boot.web.cors.enabled")).isEqualTo(false);
    }

    private static void assertTestAndExampleYaml(PropertySource<?> testYaml, PropertySource<?> example) {
        assertThat(testYaml.getProperty("spring.config.import")).isNull();
        assertThat(testYaml.getProperty("spring.cloud.nacos.discovery.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("spring.cloud.nacos.config.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("dubbo.registry.address")).isEqualTo("N/A");
        assertThat(testYaml.getProperty("ateng.cloud.dubbo.same-token.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.boot.satoken.same-token.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.boot.satoken.same-token.global-check")).isEqualTo(false);
        assertThat(testYaml.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState");

        assertThat(example.getProperty("spring.cloud.nacos.server-addr"))
                .isEqualTo("${SOLID_NACOS_SERVER:127.0.0.1:8848}");
        assertThat(example.getProperty("spring.data.redis.password"))
                .isEqualTo("${SOLID_REDIS_PASSWORD:YOUR_REDIS_PASSWORD}");
        assertThat(example.getProperty("ateng.solid.auth.session-handle-secret"))
                .isEqualTo("${SOLID_AUTH_SESSION_HANDLE_SECRET:YOUR_SESSION_HANDLE_SECRET}");
    }
}
