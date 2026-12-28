package io.github.atengk.solid.cloud.auth;

import cn.dev33.satoken.session.SaTerminalInfo;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.cloud.auth.config.ExtMemberDubboReferenceConfiguration;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.member.api.command.AppleLoginCommand;
import io.github.atengk.solid.ext.member.api.command.CheckAppVersionCommand;
import io.github.atengk.solid.ext.member.api.command.WechatAppLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.controller.MemberAuthController;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.config.spring.ReferenceBean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ateng-solid-cloud-auth} 对 {@code ext-member-auth} 的零密钥远程消费装配、
 * {@link ExtMemberDubboReferenceConfiguration} 契约、双态开关、{@code dynamic-active-timeout} 与配置围栏测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class CloudAuthExtMemberIntegrationTest {

    @Test
    @DisplayName("ExtMemberDubboReferenceConfiguration 须零字段注入且配置 3s/零重试 ReferenceBean")
    void shouldEnforceDubboReferenceContractWithoutFieldInjection() throws NoSuchMethodException {
        Class<ExtMemberDubboReferenceConfiguration> cfgClass = ExtMemberDubboReferenceConfiguration.class;
        assertThat(cfgClass.getDeclaredFields()).isEmpty();

        Method method = cfgClass.getDeclaredMethod("remoteMemberAuthServiceReferenceBean");
        assertThat(method.getReturnType()).isEqualTo(ReferenceBean.class);
        assertThat(method.getGenericReturnType()).isInstanceOf(ParameterizedType.class);
        ParameterizedType genericType = (ParameterizedType) method.getGenericReturnType();
        assertThat(genericType.getActualTypeArguments()).containsExactly(RemoteMemberAuthService.class);

        assertThat(method.isAnnotationPresent(Bean.class)).isTrue();
        DubboReference reference = method.getAnnotation(DubboReference.class);
        assertThat(reference).isNotNull();
        assertThat(reference.check()).isFalse();
        assertThat(reference.timeout()).isEqualTo(3000);
        assertThat(reference.retries()).isZero();
    }

    @Test
    @DisplayName("默认关闭态不应装配 MemberSmsOtpStore、MemberAuthController 或激活微信 SDK")
    void shouldKeepExtMemberDisabledByDefaultInCloudAuth() {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidCloudAuthApplication.class, DisabledCloudMemberStubsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--ateng.solid.cloud.dubbo.consumer-enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(MemberSmsOtpStore.class)).isEmpty();
            assertThat(ctx.getBeansOfType(MemberAuthController.class)).isEmpty();
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("member");
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.wechat.mp.enabled", Boolean.class))
                    .isNotEqualTo(Boolean.TRUE);
        }
    }

    @Test
    @DisplayName("开启态应放行匿名 X-Tenant-Id 的 boot-config、签发 7d/-1 长会话且 logout 强制鉴权")
    void shouldRouteMemberAuthAndHonorDynamicActiveTimeoutInCloudAuth() throws Exception {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidCloudAuthApplication.class, EnabledCloudMemberStubsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--ateng.solid.cloud.dubbo.consumer-enabled=false",
                        "--ateng.solid.tenant.enabled=true",
                        "--ateng.solid.ext.member.enabled=true",
                        "--ateng.solid.ext.member.mock-login-enabled=true"
                )) {
            RemoteTenantService remoteTenantService = ctx.getBean(RemoteTenantService.class);
            when(remoteTenantService.isTenantAvailable(2001L)).thenReturn(true);
            when(remoteTenantService.isTenantAvailable(9999L)).thenReturn(false);

            RemoteMemberAuthService remoteAuth = ctx.getBean(RemoteMemberAuthService.class);
            when(remoteAuth.resolveBootConfig(any())).thenReturn(
                    MemberBootConfigDTO.builder()
                            .tenantEnabled(true)
                            .effectiveTenantId(2001L)
                            .tenantName("云端测试店")
                            .wechatMpEnabled(false)
                            .mockLoginEnabled(true)
                            .build()
            );
            when(remoteAuth.loginByMock(any())).thenReturn(
                    MemberLoginResultDTO.builder()
                            .tenantId(2001L)
                            .memberId(88001L)
                            .memberNo("M88001")
                            .nickname("云端体验会员")
                            .phoneBound(true)
                            .newMember(false)
                            .deviceType("MOCK")
                            .build()
            );

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            // B91：/app/auth/boot-config 允许匿名 X-Tenant-Id（可用放行，不可用返回 101005）
            mockMvc.perform(get("/app/auth/boot-config")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.effectiveTenantId").value(2001));
            mockMvc.perform(get("/app/auth/boot-config")
                            .header(SolidConstants.TENANT_HEADER_NAME, "9999"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101005));

            // Mock 登录签发 satoken-app，校验 7d / -1
            MvcResult loginRes = mockMvc.perform(post("/app/auth/mock/login")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001")
                            .contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.tokenName").value("satoken-app"))
                    .andReturn();
            JsonNode data = mapper.readTree(loginRes.getResponse().getContentAsString()).path("data");
            String appToken = data.path("tokenValue").asText();
            StpLogic appLogic = LoginHelper.getStpLogic(SolidConstants.APP_LOGIN_TYPE);
            assertThat(appLogic.getTokenTimeout(appToken)).isGreaterThan(86400L * 6);
            assertThat(appLogic.getTokenActiveTimeoutByToken(appToken)).isEqualTo(-1L);

            // logout 未携带 satoken-app 返回 401；携带有效 satoken-app 成功注销
            mockMvc.perform(post("/app/auth/logout"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(post("/app/auth/logout").header("satoken-app", appToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 微信 App 与 Apple 原生登录匿名放行、X-App-Platform 推导设备类型并写入 loginAtEpochSec
            when(remoteAuth.loginByWechatApp(any(WechatAppLoginCommand.class))).thenAnswer(inv -> {
                WechatAppLoginCommand cmd = inv.getArgument(0);
                return MemberLoginResultDTO.builder()
                        .tenantId(2001L)
                        .memberId(88002L)
                        .memberNo("M88002")
                        .nickname("微信App会员")
                        .deviceType(cmd.getDeviceType())
                        .build();
            });
            when(remoteAuth.loginByApple(any(AppleLoginCommand.class))).thenAnswer(inv -> {
                AppleLoginCommand cmd = inv.getArgument(0);
                return MemberLoginResultDTO.builder()
                        .tenantId(2001L)
                        .memberId(88003L)
                        .memberNo("M88003")
                        .nickname("Apple会员")
                        .deviceType(cmd.getDeviceType())
                        .build();
            });

            MvcResult wxAppRes = mockMvc.perform(post("/app/auth/wx-app/login")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001")
                            .header(SolidConstants.APP_PLATFORM_HEADER_NAME, "ANDROID")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"wx-app-code-1\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String wxAppToken = mapper.readTree(wxAppRes.getResponse().getContentAsString()).path("data").path("tokenValue").asText();
            SaTerminalInfo wxTerminal = LoginHelper.getTerminalInfoByToken(SolidConstants.APP_LOGIN_TYPE, wxAppToken);
            assertThat(wxTerminal).isNotNull();
            assertThat(wxTerminal.getDeviceType()).isEqualTo("APP-ANDROID");
            assertThat(((Number) wxTerminal.getExtra("loginAtEpochSec")).longValue()).isPositive();

            MvcResult appleRes = mockMvc.perform(post("/app/auth/apple/login")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001")
                            .header(SolidConstants.APP_PLATFORM_HEADER_NAME, "IOS")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"identityToken\":\"apple-jwt-1\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String appleToken = mapper.readTree(appleRes.getResponse().getContentAsString()).path("data").path("tokenValue").asText();
            SaTerminalInfo appleTerminal = LoginHelper.getTerminalInfoByToken(SolidConstants.APP_LOGIN_TYPE, appleToken);
            assertThat(appleTerminal).isNotNull();
            assertThat(appleTerminal.getDeviceType()).isEqualTo("APP-IOS");
            assertThat(((Number) appleTerminal.getExtra("loginAtEpochSec")).longValue()).isPositive();

            // 匿名三态版本检查放行并透传至 RemoteMemberAuthService
            when(remoteAuth.checkAppVersion(any(CheckAppVersionCommand.class))).thenReturn(
                    MemberAppVersionCheckDTO.builder()
                            .updateType(MemberAppVersionCheckDTO.UPDATE_TYPE_OPTIONAL)
                            .latestVersionName("1.2.0")
                            .latestVersionCode(120)
                            .minSupportedCode(100)
                            .build()
            );
            mockMvc.perform(get("/app/auth/app-version/check")
                            .param("platform", "ANDROID")
                            .param("versionCode", "100")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.updateType").value("OPTIONAL"))
                    .andExpect(jsonPath("$.data.latestVersionCode").value(120));
        }
    }

    @Test
    @DisplayName("cloud-auth 基础、样例与 Nacos 模板均应包含成对 EXT:MEMBER_CFG 围栏且默认关闭")
    void shouldDeclareMemberConfigFencesAcrossCloudAuthTemplates() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        Path serverRoot = locateServerRoot();

        Path authBasePath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-auth/src/main/resources/application.yml");
        Path authLocalPath = serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-auth/src/main/resources/application-local.example.yml");
        Path cloudLocalPath = serverRoot.resolve("ateng-solid-cloud/application-cloud-local.example.yml");
        Path nacosAuthPath = serverRoot.resolve("deploy/nacos/ateng-solid-cloud-auth.yaml");

        for (Path path : List.of(authBasePath, authLocalPath, cloudLocalPath, nacosAuthPath)) {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            assertThat(raw).contains("# === EXT:MEMBER_CFG:START ===", "# === EXT:MEMBER_CFG:END ===");
            PropertySource<?> ps = loadYaml(loader, path.getFileName().toString(), path);
            assertThat(ps.getProperty("ateng.solid.ext.member.enabled"))
                    .isEqualTo("${SOLID_EXT_MEMBER_ENABLED:false}");
            assertThat(ps.getProperty("ateng.solid.ext.member.mock-login-enabled"))
                    .isEqualTo("${SOLID_EXT_MEMBER_MOCK_LOGIN_ENABLED:false}");
            assertThat(ps.getProperty("ateng.solid.ext.member.allow-mock-in-prod"))
                    .isEqualTo("${SOLID_EXT_MEMBER_ALLOW_MOCK_IN_PROD:false}");
        }

        for (Path path : List.of(authBasePath, nacosAuthPath)) {
            PropertySource<?> ps = loadYaml(loader, path.getFileName().toString(), path);
            assertThat(ps.getProperty("ateng.boot.satoken.tenant.allow-anonymous-header")).isEqualTo(false);
            assertThat(ps.getProperty("ateng.boot.satoken.tenant.allow-anonymous-header-paths[0]")).isEqualTo("/app/**");
            assertThat(ps.getProperty("ateng.boot.satoken.interceptor.login-type-routes.app[0]")).isEqualTo("/app/**");
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            assertThat(raw).contains("identityToken", "authorizationCode", "applePrivateKeyPem", "revokeToken");
        }
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    private static PropertySource<?> loadYaml(YamlPropertySourceLoader loader, String name, Path path) throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new FileSystemResource(path));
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

    @TestConfiguration(proxyBeanMethods = false)
    static class DisabledCloudMemberStubsConfig {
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
        RemoteMemberAuthService remoteMemberAuthService() {
            return mock(RemoteMemberAuthService.class);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class EnabledCloudMemberStubsConfig extends DisabledCloudMemberStubsConfig {
    }
}
