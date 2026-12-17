package io.github.atengk.solid.cloud.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.cloud.dubbo.filter.DubboContextPropagationFilter;
import io.github.atengk.cloud.dubbo.properties.AtengDubboContextProperties;
import io.github.atengk.cloud.dubbo.properties.AtengDubboProperties;
import io.github.atengk.solid.cloud.auth.extension.CloudExtensionCatalogProvider;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.i18n.NoopSolidI18nTranslator;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import io.github.atengk.solid.ext.i18n.runtime.translator.DynamicSolidI18nTranslator;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.apache.dubbo.common.URL;
import org.apache.dubbo.rpc.AppResponse;
import org.apache.dubbo.rpc.Invoker;
import org.apache.dubbo.rpc.RpcContext;
import org.apache.dubbo.rpc.RpcInvocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ateng-solid-cloud-auth} 无库认证壳挂载 {@code ext-i18n-runtime} 开关双态、
 * 登录前零跨服 Dubbo RPC 暴露 {@code "i18n"} 元数据与 {@code [C22]} 双向语种透传集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class CloudAuthExtI18nIntegrationTest {

    @AfterEach
    void cleanupLocaleAndRpcContexts() {
        LocaleContextHolder.resetLocaleContext();
        RpcContext.removeClientAttachment();
        RpcContext.removeServerAttachment();
    }

    @Test
    @DisplayName("默认关闭态下应当隐藏 i18n 登录扩展、回退 Noop 翻译器且零跨服 RPC")
    void shouldHideI18nAndUseNoopTranslatorWhenDisabledInCloudAuth() throws Exception {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidCloudAuthApplication.class, RemoteStubsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--ateng.solid.cloud.dubbo.consumer-enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("i18n");
            assertThat(ctx.getBean(SolidI18nTranslator.class)).isInstanceOf(NoopSolidI18nTranslator.class);
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.i18n.enabled", Boolean.class)).isFalse();

            RemoteExtensionService remoteExtensionService = ctx.getBean(RemoteExtensionService.class);
            MockMvc mockMvc = buildMockMvc(ctx);
            MvcResult res = mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();

            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JsonNode extensions = mapper.readTree(res.getResponse().getContentAsString())
                    .path("data").path("loginExtensions");
            for (JsonNode item : extensions) {
                assertThat(item.path("id").asText()).isNotEqualTo("i18n");
            }
            verifyNoInteractions(remoteExtensionService);
        }
    }

    @Test
    @DisplayName("开启态应当零跨服 Dubbo RPC 暴露 i18n 登录扩展并验证 C22 DubboContextPropagationFilter 双向语种透传")
    void shouldExposeI18nBeforeLoginWithoutRpcAndPropagateLocaleBidirectionally() throws Exception {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidCloudAuthApplication.class, RemoteStubsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--ateng.solid.cloud.dubbo.consumer-enabled=false",
                        "--ateng.solid.ext.i18n.enabled=true",
                        "--ateng.solid.ext.i18n.default-locale=zh-CN"
                )) {
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.i18n.enabled", Boolean.class)).isTrue();
            assertThat(ctx.getBean(SolidI18nTranslator.class)).isInstanceOf(DynamicSolidI18nTranslator.class);

            CloudExtensionCatalogProvider catalogProvider = ctx.getBean(CloudExtensionCatalogProvider.class);
            RemoteExtensionService remoteExtensionService = ctx.getBean(RemoteExtensionService.class);

            List<ExtensionDescriptorDTO> beforeLogin = catalogProvider.listBeforeLoginDescriptors();
            ExtensionDescriptorDTO i18nDesc = beforeLogin.stream()
                    .filter(item -> "i18n".equals(item.getExtensionId()))
                    .findFirst()
                    .orElse(null);
            assertThat(i18nDesc).isNotNull();
            assertThat(i18nDesc.isExposeBeforeLogin()).isTrue();
            assertThat(i18nDesc.isMonolithOnlyForFrontend()).isFalse();
            assertThat(i18nDesc.isTenantPackageGated()).isFalse();
            assertThat(i18nDesc.getBeforeLoginMetadata())
                    .containsEntry("defaultLocale", "zh-CN")
                    .containsEntry("languagesPath", "/public/ext/i18n/languages")
                    .containsEntry("bundlePath", "/public/ext/i18n/bundle");

            MockMvc mockMvc = buildMockMvc(ctx);
            MvcResult res = mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();

            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JsonNode extensions = mapper.readTree(res.getResponse().getContentAsString())
                    .path("data").path("loginExtensions");
            JsonNode i18nNode = null;
            for (JsonNode item : extensions) {
                if ("i18n".equals(item.path("id").asText())) {
                    i18nNode = item;
                    break;
                }
            }
            assertThat(i18nNode).isNotNull();
            assertThat(i18nNode.path("metadata").path("defaultLocale").asText()).isEqualTo("zh-CN");
            assertThat(i18nNode.path("metadata").path("languagesPath").asText()).isEqualTo("/public/ext/i18n/languages");
            assertThat(i18nNode.path("metadata").path("bundlePath").asText()).isEqualTo("/public/ext/i18n/bundle");
            verifyNoInteractions(remoteExtensionService);

            // [C22] 验证消费端出站写入 Accept-Language 及提供端入站还原/退出精准清理 LocaleContextHolder
            AtengDubboProperties dubboProperties = ctx.getBeanProvider(AtengDubboProperties.class)
                    .getIfAvailable(AtengDubboProperties::new);
            AtengDubboContextProperties ctxProps = dubboProperties.getContext() != null
                    ? dubboProperties.getContext()
                    : new AtengDubboContextProperties();
            assertThat(ctxProps.isPropagateLocale()).isTrue();

            DubboContextPropagationFilter filter = new DubboContextPropagationFilter();
            @SuppressWarnings("unchecked")
            Invoker<Object> consumerInvoker = mock(Invoker.class);
            when(consumerInvoker.getUrl())
                    .thenReturn(URL.valueOf("tri://127.0.0.1:30102/io.github.atengk.TestService?side=consumer"));
            when(consumerInvoker.invoke(any())).thenReturn(new AppResponse("ok"));

            RpcInvocation outboundInvocation = new RpcInvocation();
            LocaleContextHolder.setLocale(Locale.US);
            filter.invoke(consumerInvoker, outboundInvocation);
            assertThat(outboundInvocation.getAttachment(DubboContextPropagationFilter.ACCEPT_LANGUAGE))
                    .isEqualTo("en-US");

            @SuppressWarnings("unchecked")
            Invoker<Object> providerInvoker = mock(Invoker.class);
            when(providerInvoker.getUrl())
                    .thenReturn(URL.valueOf("tri://127.0.0.1:30102/io.github.atengk.TestService?side=provider"));
            AtomicReference<String> observedLocaleInProvider = new AtomicReference<>();
            when(providerInvoker.invoke(any())).thenAnswer(invocation -> {
                observedLocaleInProvider.set(LocaleContextHolder.getLocale().toLanguageTag());
                return new AppResponse("ok");
            });

            LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
            RpcInvocation inboundInvocation = new RpcInvocation();
            inboundInvocation.setAttachment(DubboContextPropagationFilter.ACCEPT_LANGUAGE, "ja-JP");
            filter.invoke(providerInvoker, inboundInvocation);

            assertThat(observedLocaleInProvider.get()).isEqualTo("ja-JP");
            assertThat(LocaleContextHolder.getLocale().toLanguageTag()).isEqualTo("zh-CN");
        }
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RemoteStubsConfig {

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
}
