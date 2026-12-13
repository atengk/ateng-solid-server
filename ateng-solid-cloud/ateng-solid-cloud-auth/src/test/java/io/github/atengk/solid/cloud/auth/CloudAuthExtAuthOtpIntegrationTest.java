package io.github.atengk.solid.cloud.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mail.model.MailSendResult;
import io.github.atengk.boot.mail.template.MailTemplate;
import io.github.atengk.boot.sms.model.SmsRequest;
import io.github.atengk.boot.sms.model.SmsResult;
import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthPostAuthenticateHook;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.otp.env.ExtAuthOtpEnvironmentPostProcessor;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ateng-solid-cloud-auth} 微服务无库认证壳对 {@code ext-auth-otp} 的双态开关装配、
 * 零跨服 RPC 登录前探测、跨壳 {@code getAuthUserByPhone/Email} 联动与后置钩子原子阻断集成测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class CloudAuthExtAuthOtpIntegrationTest {

    private static final Pattern EMAIL_OTP_CODE_PATTERN = Pattern.compile(">(\\d{4,8})<");

    @Test
    @DisplayName("默认关闭态应当零装配 auth-otp、默认关闭底座短信且 /send 返回 404")
    void shouldKeepExtAuthOtpAndSmsDisabledByDefaultInCloudAuth() throws Exception {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidCloudAuthApplication.class, DisabledRemoteStubsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--ateng.solid.cloud.dubbo.consumer-enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("auth-otp");
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.sms.enabled", Boolean.class)).isFalse();

            MockMvc mockMvc = buildMockMvc(ctx);
            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledGrantTypes.length()").value(1))
                    .andExpect(jsonPath("$.data.enabledGrantTypes[0]").value("password"))
                    .andExpect(jsonPath("$.data.loginExtensions").isEmpty());

            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"sms\",\"target\":\"13800138000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    @Test
    @DisplayName("开启态应当零跨服 RPC 暴露 login-config、联动按手机/邮箱远程查询并执行 AuthPostAuthenticateHook")
    void shouldExposeBeforeLoginWithoutRpcAndLinkRemotePhoneEmailQueriesAndHooks() throws Exception {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidCloudAuthApplication.class, EnabledOtpCloudStubsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--ateng.solid.cloud.dubbo.consumer-enabled=false",
                        "--ateng.solid.tenant.enabled=false",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.ext.auth-otp.enabled=true",
                        "--ateng.solid.ext.auth-otp.sms.enabled=true",
                        "--ateng.solid.ext.auth-otp.sms.channel=mock",
                        "--ateng.solid.ext.auth-otp.sms.template-id=OTP_CLOUD_TPL",
                        "--ateng.solid.ext.auth-otp.email.enabled=true"
                )) {
            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            RemoteUserService remoteUserService = ctx.getBean(RemoteUserService.class);
            RemoteTenantService remoteTenantService = ctx.getBean(RemoteTenantService.class);
            RemotePermissionService remotePermissionService = ctx.getBean(RemotePermissionService.class);
            RemoteExtensionService remoteExtensionService = ctx.getBean(RemoteExtensionService.class);
            EnabledOtpCloudStubsConfig.CloudOtpProbe probe = ctx.getBean(EnabledOtpCloudStubsConfig.CloudOtpProbe.class);

            TenantAuthDTO platformTenant = TenantAuthDTO.builder()
                    .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                    .tenantCode(SolidConstants.PLATFORM_TENANT_CODE)
                    .tenantName("平台默认租户")
                    .status(CommonStatusEnum.NORMAL.getCode())
                    .build();
            when(remoteTenantService.getTenantByCode(SolidConstants.PLATFORM_TENANT_CODE)).thenReturn(platformTenant);
            when(remoteTenantService.getTenantById(SolidConstants.PLATFORM_TENANT_ID)).thenReturn(platformTenant);
            when(remoteTenantService.isTenantAvailable(SolidConstants.PLATFORM_TENANT_ID)).thenReturn(true);

            AdminAuthUserDTO alice = AdminAuthUserDTO.builder()
                    .userId(1001L)
                    .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                    .username("cloud_alice")
                    .nickname("Cloud Alice")
                    .status(CommonStatusEnum.NORMAL.getCode())
                    .build();
            when(remoteUserService.getAuthUserByPhone(SolidConstants.PLATFORM_TENANT_ID, "13800138000"))
                    .thenReturn(alice);
            when(remoteUserService.getAuthUserByEmail(SolidConstants.PLATFORM_TENANT_ID, "cloud_alice@example.com"))
                    .thenReturn(alice);
            when(remotePermissionService.getRoleKeysByUserId(SolidConstants.PLATFORM_TENANT_ID, 1001L))
                    .thenReturn(List.of("admin"));

            // 1. 登录前配置零跨服 RPC，直接由本地描述符输出 auth-otp 元数据
            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.loginExtensions[0].id").value("auth-otp"))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.smsEnabled").value(true))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.emailEnabled").value(true));
            verifyNoInteractions(remoteExtensionService);

            // 2. 短信发码并统一登录（触发 AuthPostAuthenticateHook）
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"sms\",\"target\":\"13800138000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.maskedTarget").value("138****8000"));
            String smsCode = probe.lastSmsCode.get();
            assertThat(smsCode).matches("\\d{6}");

            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "sms",
                                    "extras", Map.of("target", "13800138000", "code", smsCode)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.tokenValue").isNotEmpty());
            assertThat(probe.hookCalls.get()).isEqualTo(1);
            verify(remoteUserService, Mockito.times(2))
                    .getAuthUserByPhone(SolidConstants.PLATFORM_TENANT_ID, "13800138000");

            // 3. 邮箱发码并在后置钩子阻断时原子拒发令牌且不回滚已核销 OTP
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"email\",\"target\":\"cloud_alice@example.com\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            String emailCode = probe.lastEmailCode.get();
            assertThat(emailCode).matches("\\d{6}");

            probe.rejectHook.set(true);
            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "email",
                                    "extras", Map.of("target", "cloud_alice@example.com", "code", emailCode)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101002));

            probe.rejectHook.set(false);
            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "email",
                                    "extras", Map.of("target", "cloud_alice@example.com", "code", emailCode)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112003));
        }
    }

    @Test
    @DisplayName("Cloud 认证壳配置、本地样例与 Nacos 模板应当拆出共享 SMS_MAIL 围栏且支持 PostProcessor 三态推导")
    void shouldMatchAuthOtpConfigFencesAcrossCloudAuthAndNacosTemplates() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        Path serverRoot = locateServerRoot();

        org.springframework.core.io.Resource authBaseRes = new ClassPathResource("application.yml");
        org.springframework.core.io.Resource authLocalRes = new ClassPathResource("application-local.example.yml");
        org.springframework.core.io.Resource cloudLocalRes =
                new FileSystemResource(serverRoot.resolve("ateng-solid-cloud/application-cloud-local.example.yml"));
        org.springframework.core.io.Resource nacosAuthRes =
                new FileSystemResource(serverRoot.resolve("deploy/nacos/ateng-solid-cloud-auth.yaml"));

        PropertySource<?> authBase = loadYaml(loader, "auth-base", authBaseRes);
        PropertySource<?> authLocal = loadYaml(loader, "auth-local-ex", authLocalRes);
        PropertySource<?> cloudLocal = loadYaml(loader, "cloud-local-ex", cloudLocalRes);
        PropertySource<?> nacosAuth = loadYaml(loader, "nacos-auth", nacosAuthRes);

        for (org.springframework.core.io.Resource res : List.of(authBaseRes, authLocalRes, cloudLocalRes, nacosAuthRes)) {
            String rawText = res.getContentAsString(StandardCharsets.UTF_8);
            assertThat(rawText).contains(
                    "# === EXT:SMS_MAIL_SHARED_CFG:START ===",
                    "# === EXT:SMS_MAIL_SHARED_CFG:END ===",
                    "# === EXT:AUTH_OTP_CFG:START ===",
                    "# === EXT:AUTH_OTP_CFG:END ==="
            );
        }

        for (PropertySource<?> ps : List.of(authBase, authLocal, cloudLocal, nacosAuth)) {
            assertThat(ps.getProperty("ateng.boot.sms.enabled")).isNull();
            assertThat(ps.getProperty("ateng.solid.ext.auth-otp.enabled"))
                    .isEqualTo("${SOLID_EXT_AUTH_OTP_ENABLED:false}");
            assertThat(ps.getProperty("ateng.solid.ext.auth-otp.sms.enabled"))
                    .isEqualTo("${SOLID_EXT_AUTH_OTP_SMS_ENABLED:false}");
            assertThat(ps.getProperty("ateng.solid.ext.auth-otp.email.enabled"))
                    .isEqualTo("${SOLID_EXT_AUTH_OTP_EMAIL_ENABLED:false}");
        }

        ExtAuthOtpEnvironmentPostProcessor processor = new ExtAuthOtpEnvironmentPostProcessor();

        MockEnvironment defaultEnv = new MockEnvironment();
        defaultEnv.getPropertySources().addLast(authBase);
        processor.postProcessEnvironment(defaultEnv, new SpringApplication(Object.class));
        assertThat(defaultEnv.getProperty("ateng.boot.sms.enabled", Boolean.class)).isFalse();
        assertThat(defaultEnv.getProperty("ateng.boot.mail.enabled", Boolean.class)).isFalse();

        MockEnvironment legacySmsEnv = new MockEnvironment().withProperty("SOLID_SMS_ENABLED", "true");
        legacySmsEnv.getPropertySources().addLast(authBase);
        processor.postProcessEnvironment(legacySmsEnv, new SpringApplication(Object.class));
        assertThat(legacySmsEnv.getProperty("ateng.boot.sms.enabled", Boolean.class)).isTrue();

        MockEnvironment otpSmsEnabledEnv = new MockEnvironment()
                .withProperty("SOLID_EXT_AUTH_OTP_ENABLED", "true")
                .withProperty("SOLID_EXT_AUTH_OTP_SMS_ENABLED", "true");
        otpSmsEnabledEnv.getPropertySources().addLast(authBase);
        processor.postProcessEnvironment(otpSmsEnabledEnv, new SpringApplication(Object.class));
        assertThat(otpSmsEnabledEnv.getProperty("ateng.boot.sms.enabled", Boolean.class)).isTrue();
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    private static PropertySource<?> loadYaml(
            YamlPropertySourceLoader loader,
            String name,
            org.springframework.core.io.Resource resource
    ) throws IOException {
        List<PropertySource<?>> sources = loader.load(name, resource);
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
    static class DisabledRemoteStubsConfig {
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

    @TestConfiguration(proxyBeanMethods = false)
    static class EnabledOtpCloudStubsConfig {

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
        CloudOtpProbe cloudOtpProbe() {
            return new CloudOtpProbe();
        }

        @Bean
        AuthPostAuthenticateHook capturingPostHook(CloudOtpProbe probe) {
            return new AuthPostAuthenticateHook() {
                @Override
                public void afterAuthenticate(AuthGrantCommand command, AuthenticatedPrincipal principal) {
                    probe.hookCalls.incrementAndGet();
                    if (probe.rejectHook.get()) {
                        throw new BusinessException(101002, "自定义认证后置钩子阻断");
                    }
                }
            };
        }

        @Bean
        @Primary
        SmsTemplate capturingSmsTemplate(CloudOtpProbe probe) {
            SmsTemplate smsTemplate = Mockito.mock(SmsTemplate.class);
            SmsProperties smsProps = new SmsProperties();
            smsProps.setDefaultChannel("mock");
            when(smsTemplate.getProperties()).thenReturn(smsProps);
            when(smsTemplate.send(any(SmsRequest.class))).thenAnswer(invocation -> {
                SmsRequest req = invocation.getArgument(0);
                Object code = req.getParams().getMapParams().get("code");
                probe.lastSmsCode.set(code != null ? code.toString() : null);
                return SmsResult.mock("mock", "biz-cloud-1", "req-cloud-1");
            });
            return smsTemplate;
        }

        @Bean
        @Primary
        MailTemplate capturingMailTemplate(CloudOtpProbe probe) {
            MailTemplate mailTemplate = Mockito.mock(MailTemplate.class);
            when(mailTemplate.sendHtml(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
                Matcher matcher = EMAIL_OTP_CODE_PATTERN.matcher(invocation.getArgument(2));
                probe.lastEmailCode.set(matcher.find() ? matcher.group(1) : null);
                return MailSendResult.builder().success(true).build();
            });
            when(mailTemplate.sendHtml(anyString(), anyString(), anyString(), anyString())).thenAnswer(invocation -> {
                Matcher matcher = EMAIL_OTP_CODE_PATTERN.matcher(invocation.getArgument(3));
                probe.lastEmailCode.set(matcher.find() ? matcher.group(1) : null);
                return MailSendResult.builder().success(true).build();
            });
            return mailTemplate;
        }

        static final class CloudOtpProbe {
            final AtomicInteger hookCalls = new AtomicInteger();
            final AtomicBoolean rejectHook = new AtomicBoolean(false);
            final AtomicReference<String> lastSmsCode = new AtomicReference<>();
            final AtomicReference<String> lastEmailCode = new AtomicReference<>();
        }
    }
}
