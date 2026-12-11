package io.github.atengk.solid.cloud.auth;

import io.github.atengk.solid.cloud.auth.config.ExtAuthMfaDubboReferenceConfiguration;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import io.github.atengk.solid.ext.auth.mfa.auth.grant.MfaAuthGrantHandler;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStore;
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
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ateng-solid-cloud-auth} 微服务无库认证壳对 {@code ext-auth-mfa} 的双态开关装配、
 * {@link ExtAuthMfaDubboReferenceConfiguration} 消费端契约、零跨服 RPC `/login-config`、
 * 配置围栏与三壳 6 项 MFA 操作日志脱敏参数校验集成测试。
 *
 * @author Ateng
 * @since 2026-12-11
 */
class CloudAuthExtAuthMfaIntegrationTest {

    @Test
    @DisplayName("ExtAuthMfaDubboReferenceConfiguration 应当严守零字段注入且配置 3s/零重试 ReferenceBean")
    void shouldEnforceDubboReferenceContractWithoutFieldInjection() throws NoSuchMethodException {
        Class<ExtAuthMfaDubboReferenceConfiguration> cfgClass = ExtAuthMfaDubboReferenceConfiguration.class;
        assertThat(cfgClass.getDeclaredFields()).isEmpty();

        Method method = cfgClass.getDeclaredMethod("remoteMfaCredentialServiceReferenceBean");
        assertThat(method.getReturnType()).isEqualTo(ReferenceBean.class);
        assertThat(method.getGenericReturnType()).isInstanceOf(ParameterizedType.class);
        ParameterizedType genericType = (ParameterizedType) method.getGenericReturnType();
        assertThat(genericType.getActualTypeArguments()).containsExactly(RemoteMfaCredentialService.class);

        assertThat(method.isAnnotationPresent(Bean.class)).isTrue();
        DubboReference reference = method.getAnnotation(DubboReference.class);
        assertThat(reference).isNotNull();
        assertThat(reference.check()).isFalse();
        assertThat(reference.timeout()).isEqualTo(3000);
        assertThat(reference.retries()).isZero();
    }

    @Test
    @DisplayName("默认关闭态应当零装配 auth-mfa 组件，且完整加载 6 项 MFA 日志脱敏排除参数")
    void shouldKeepExtAuthMfaDisabledByDefaultInCloudAuth() throws Exception {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidCloudAuthApplication.class, CloudAuthMfaStubsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--ateng.solid.cloud.dubbo.consumer-enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(MfaChallengeStore.class)).isEmpty();
            assertThat(ctx.getBeansOfType(MfaAuthGrantHandler.class)).isEmpty();
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("auth-mfa");
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.mfa.enabled", Boolean.class)).isFalse();

            List<String> excludeParams = Binder.get(ctx.getEnvironment())
                    .bind("ateng.boot.web.operate-log.default-exclude-params", Bindable.listOf(String.class))
                    .orElse(List.of());
            assertThat(excludeParams).contains(
                    "challengeToken",
                    "mfaChallengeToken",
                    "totpCode",
                    "recoveryCode",
                    "totpSecret",
                    "verifyCode"
            );

            MockMvc mockMvc = buildMockMvc(ctx);
            mockMvc.perform(post("/admin/ext/auth-mfa/setup/init")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"challengeToken\":\"tkt-1\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    @Test
    @DisplayName("开启态应当零跨服 RPC 暴露 auth-mfa 且从 enabledGrantTypes 过滤 mfa，匿名 /setup/init 生效")
    void shouldExposeMfaDescriptorWithoutMfaInEnabledGrantTypesWhenEnabledInCloudAuth() throws Exception {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidCloudAuthApplication.class, CloudAuthMfaStubsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--ateng.solid.cloud.dubbo.consumer-enabled=false",
                        "--ateng.solid.tenant.enabled=false",
                        "--ateng.solid.ext.auth-mfa.enabled=true",
                        "--ateng.solid.ext.auth-mfa.enforce-policy=SUPER_ADMIN_ONLY"
                )) {
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.mfa.enabled", Boolean.class)).isTrue();
            MockMvc mockMvc = buildMockMvc(ctx);
            RemoteExtensionService remoteExtensionService = ctx.getBean(RemoteExtensionService.class);
            RemoteMfaCredentialService remoteMfaService = ctx.getBean(RemoteMfaCredentialService.class);

            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledGrantTypes", not(hasItem("mfa"))))
                    .andExpect(jsonPath("$.data.loginExtensions[0].id").value("auth-mfa"))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.enforcePolicy").value("SUPER_ADMIN_ONLY"))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.totpDigits").value(6))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.totpPeriodSeconds").value(30));
            verifyNoInteractions(remoteExtensionService, remoteMfaService);

            // 匿名强制首绑端点对失效挑战令牌返回 115002
            mockMvc.perform(post("/admin/ext/auth-mfa/setup/init")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"challengeToken\":\"nonexistent-challenge-token\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID.getCode()));
        }
    }

    @Test
    @DisplayName("Cloud 三壳配置、本地样例、单体配置与 Nacos 认证/系统模板应当完整声明 AUTH_MFA_CFG 围栏与 6 项日志脱敏")
    void shouldMatchAuthMfaConfigFencesAndOperateLogExcludeParamsAcrossTemplates() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        Path serverRoot = locateServerRoot();

        PropertySource<?> bootstrapBase = loadYaml(
                loader,
                "bootstrap-base",
                new FileSystemResource(serverRoot.resolve("ateng-solid-bootstrap/src/main/resources/application.yml"))
        );
        PropertySource<?> authBase = loadYaml(loader, "auth-base", new ClassPathResource("application.yml"));
        PropertySource<?> authLocal = loadYaml(
                loader, "auth-local-ex", new ClassPathResource("application-local.example.yml")
        );
        PropertySource<?> cloudLocal = loadYaml(
                loader,
                "cloud-local-ex",
                new FileSystemResource(serverRoot.resolve("ateng-solid-cloud/application-cloud-local.example.yml"))
        );
        PropertySource<?> systemBase = loadYaml(
                loader,
                "system-base",
                new FileSystemResource(serverRoot.resolve("ateng-solid-cloud/ateng-solid-cloud-system/src/main/resources/application.yml"))
        );
        PropertySource<?> nacosAuth = loadYaml(
                loader,
                "nacos-auth",
                new FileSystemResource(serverRoot.resolve("deploy/nacos/ateng-solid-cloud-auth.yaml"))
        );
        PropertySource<?> nacosSystem = loadYaml(
                loader,
                "nacos-system",
                new FileSystemResource(serverRoot.resolve("deploy/nacos/ateng-solid-cloud-system.yaml"))
        );

        for (PropertySource<?> ps : List.of(bootstrapBase, authBase, authLocal, cloudLocal, systemBase, nacosAuth, nacosSystem)) {
            assertThat(ps.getProperty("ateng.boot.mfa.enabled"))
                    .isEqualTo("${SOLID_EXT_AUTH_MFA_ENABLED:${ateng.solid.ext.auth-mfa.enabled:false}}");
            assertThat(ps.getProperty("ateng.solid.ext.auth-mfa.enabled"))
                    .isEqualTo("${SOLID_EXT_AUTH_MFA_ENABLED:false}");
        }

        for (PropertySource<?> ps : List.of(bootstrapBase, authBase, systemBase, nacosAuth, nacosSystem)) {
            List<String> excludes = collectExcludeParams(ps);
            assertThat(excludes).contains(
                    "challengeToken",
                    "mfaChallengeToken",
                    "totpCode",
                    "recoveryCode",
                    "totpSecret",
                    "verifyCode"
            );
        }
    }

    private static List<String> collectExcludeParams(PropertySource<?> ps) {
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        for (int i = 0; i < 64; i++) {
            Object val = ps.getProperty("ateng.boot.web.operate-log.default-exclude-params[" + i + "]");
            if (val == null) {
                break;
            }
            list.add(val.toString());
        }
        return list;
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
    static class CloudAuthMfaStubsConfig {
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
        RemoteMfaCredentialService remoteMfaCredentialService() {
            return mock(RemoteMfaCredentialService.class);
        }
    }
}
