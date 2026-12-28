package io.github.atengk.solid.security;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.autoconfigure.AtengSaTokenAutoConfiguration;
import io.github.atengk.boot.satoken.cache.UserRolePermissionLoader;
import io.github.atengk.boot.satoken.spi.TenantHeaderSwitchValidator;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.web.audit.OperateLogStorageProvider;
import io.github.atengk.boot.web.autoconfigure.AtengWebAutoConfiguration;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code ateng-solid-security} 核心 SPI 实现与 {@link SolidSecurityAutoConfiguration} 按需条件装配单元测试。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class SolidSecuritySpiTest {

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("SolidUserRolePermissionLoader 应当隔离非 admin 体系、支持前缀 ID 与租户上下文回退")
    void shouldLoadRolesAndPermissionsForAdminAndIsolateOtherLoginTypes() {
        RemotePermissionService permissionService = mock(RemotePermissionService.class);
        when(permissionService.getRoleKeysByUserId(2001L, 9001L)).thenReturn(List.of("ops_mgr"));
        when(permissionService.getRoleKeysByUserId(0L, 1L)).thenReturn(List.of(SolidConstants.SUPER_ADMIN_ROLE));
        when(permissionService.getPermissionsByRoleKey(2001L, "ops_mgr")).thenReturn(List.of("system:user:list"));
        when(permissionService.getDirectPermissionsByUserId(2001L, 9001L)).thenReturn(List.of("system:post:list"));

        SolidUserRolePermissionLoader loader = new SolidUserRolePermissionLoader(permissionService);

        assertThat(loader.loadRolesByUserId("admin:9001", "admin", "2001")).containsExactly("ops_mgr");
        assertThat(loader.loadPermissionsByRole(" ops_mgr ", "admin", "2001"))
                .containsExactly("system:user:list");
        assertThat(loader.loadDirectPermissionsByUserId("9001", "admin", "2001"))
                .containsExactly("system:post:list");

        // 空 tenantId 先读取 TenantContextHolder，未绑定时回退 0L
        TenantContextHolder.setTenantId(2001L);
        assertThat(loader.loadRolesByUserId("9001")).containsExactly("ops_mgr");
        TenantContextHolder.clear();
        assertThat(loader.loadRolesByUserId("1", null, null))
                .containsExactly(SolidConstants.SUPER_ADMIN_ROLE);

        // 非 admin 体系或非法入参一律返回空集合且不穿透 RPC
        assertThat(loader.loadRolesByUserId("9001", "portal", "2001")).isEmpty();
        assertThat(loader.loadPermissionsByRole("ops_mgr", "app", "2001")).isEmpty();
        assertThat(loader.loadDirectPermissionsByUserId("9001", "portal", "2001")).isEmpty();
        assertThat(loader.loadRolesByUserId("not-a-num", "admin", "2001")).isEmpty();
        assertThat(loader.loadRolesByUserId("9001", "admin", "bad-tenant")).isEmpty();
        assertThat(loader.loadPermissionsByRole("  ", "admin", "2001")).isEmpty();
    }

    @Test
    @DisplayName("TenantHeaderSwitchValidatorImpl 应当在匿名、非法参数、单租户非零及不可用租户时抛出 100002")
    void shouldValidateTenantHeaderSwitchAndThrow100002OnInvalidTargets() {
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        when(tenantService.isTenantAvailable(0L)).thenReturn(true);
        when(tenantService.isTenantAvailable(2001L)).thenReturn(true);
        when(tenantService.isTenantAvailable(2002L)).thenReturn(false);

        SolidTenantProperties singleProps = new SolidTenantProperties();
        singleProps.setEnabled(false);
        TenantHeaderSwitchValidatorImpl singleValidator = new TenantHeaderSwitchValidatorImpl(tenantService, singleProps);

        assertThat(singleValidator.validate("0", "0", SolidConstants.ADMIN_LOGIN_TYPE, false)).isTrue();
        assertInvalidSwitch(singleValidator, "2001", false);

        SolidTenantProperties multiProps = new SolidTenantProperties();
        multiProps.setEnabled(true);
        TenantHeaderSwitchValidatorImpl multiValidator = new TenantHeaderSwitchValidatorImpl(tenantService, multiProps);

        assertThat(multiValidator.validate("2001", "0", SolidConstants.ADMIN_LOGIN_TYPE, false)).isTrue();
        assertInvalidSwitch(multiValidator, "0", true);
        assertInvalidSwitch(multiValidator, " ", false);
        assertInvalidSwitch(multiValidator, "abc", false);
        assertInvalidSwitch(multiValidator, "-1", false);
        assertInvalidSwitch(multiValidator, "2002", false);
    }

    @Test
    @DisplayName("TenantHeaderSwitchValidatorImpl 匿名请求仅放行 app 体系并统一抛 101005，其余体系保持 100002 硬拒绝")
    void shouldValidateAppAnonymousTenantHeaderAndRejectOtherAnonymousLoginTypes() {
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        when(tenantService.isTenantAvailable(0L)).thenReturn(true);
        when(tenantService.isTenantAvailable(2001L)).thenReturn(true);
        when(tenantService.isTenantAvailable(2002L)).thenReturn(false);

        SolidTenantProperties singleProps = new SolidTenantProperties();
        singleProps.setEnabled(false);
        TenantHeaderSwitchValidatorImpl singleValidator = new TenantHeaderSwitchValidatorImpl(tenantService, singleProps);

        assertThat(singleValidator.validate("0", null, SolidConstants.APP_LOGIN_TYPE, true)).isTrue();
        assertAppAnonymousUnavailable(singleValidator, "2001");
        assertAppAnonymousUnavailable(singleValidator, " ");
        assertAppAnonymousUnavailable(singleValidator, "abc");
        assertAppAnonymousUnavailable(singleValidator, "-1");

        SolidTenantProperties multiProps = new SolidTenantProperties();
        multiProps.setEnabled(true);
        TenantHeaderSwitchValidatorImpl multiValidator = new TenantHeaderSwitchValidatorImpl(tenantService, multiProps);

        assertThat(multiValidator.validate("2001", null, SolidConstants.APP_LOGIN_TYPE, true)).isTrue();
        assertAppAnonymousUnavailable(multiValidator, "2002");

        // 管理端与其它未授权体系的匿名请求仍须抛出 100002
        assertInvalidSwitch(multiValidator, "2001", true);
        assertThatThrownBy(() -> multiValidator.validate("2001", null, "portal", true))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.INVALID_TENANT_SWITCH.getCode());
    }

    @Test
    @DisplayName("TenantAvailabilityInterceptor 应当在普通租户不可用时立即注销会话并抛出 101005")
    void shouldLogoutOrdinaryTenantAndThrow101005WhenTenantUnavailable() {
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        when(tenantService.isTenantAvailable(2001L)).thenReturn(true);
        when(tenantService.isTenantAvailable(2002L)).thenReturn(false);

        SolidTenantProperties props = new SolidTenantProperties();
        props.setEnabled(true);
        TenantAvailabilityInterceptor interceptor = new TenantAvailabilityInterceptor(tenantService, props);

        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        Object handler = new Object();

        try (MockedStatic<LoginHelper> loginHelper = Mockito.mockStatic(LoginHelper.class)) {
            // 未登录直接放行
            loginHelper.when(() -> LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(false);
            assertThat(interceptor.preHandle(request, response, handler)).isTrue();
            verifyNoInteractions(tenantService);

            // 平台租户 0 直接放行
            loginHelper.when(() -> LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(true);
            loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("0");
            assertThat(interceptor.preHandle(request, response, handler)).isTrue();

            // 有效普通租户放行
            loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            assertThat(interceptor.preHandle(request, response, handler)).isTrue();
            loginHelper.verify(() -> LoginHelper.logout(anyString()), never());

            // 停用普通租户 -> 注销 + 101005
            loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2002");
            assertThatThrownBy(() -> interceptor.preHandle(request, response, handler))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException biz = (BusinessException) ex;
                        assertThat(biz.getCode()).isEqualTo(SolidConstants.TENANT_UNAVAILABLE_CODE);
                        assertThat(biz.getMsg()).isEqualTo(SolidConstants.TENANT_UNAVAILABLE_MSG);
                    });
            loginHelper.verify(() -> LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE));

            // 多租户关闭状态下普通租户会话 -> 注销 + 101005
            props.setEnabled(false);
            loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            assertThatThrownBy(() -> interceptor.preHandle(request, response, handler))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(SolidConstants.TENANT_UNAVAILABLE_CODE);
            loginHelper.verify(() -> LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE), Mockito.times(2));
        }

        // SolidSecurityWebMvcConfigurer 注册断言（/admin/** 与 /app/**, order=10）
        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration registration = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(interceptor)).thenReturn(registration);
        when(registration.addPathPatterns(any(String[].class))).thenReturn(registration);
        when(registration.excludePathPatterns(any(String[].class))).thenReturn(registration);
        when(registration.order(anyInt())).thenReturn(registration);

        SolidSecurityWebMvcConfigurer configurer = new SolidSecurityWebMvcConfigurer(interceptor);
        configurer.addInterceptors(registry);
        verify(registry).addInterceptor(interceptor);
        verify(registration).addPathPatterns("/admin/**", "/app/**");
        verify(registration).excludePathPatterns(
                "/admin/auth/login-config",
                "/admin/auth/captcha",
                "/admin/auth/login",
                "/admin/auth/logout",
                "/admin/ext/auth-otp/send",
                "/admin/ext/auth-social/authorize",
                "/admin/ext/auth-social/callback",
                "/admin/ext/auth-mfa/setup/**",
                "/admin/ext/screen/ws",
                "/app/auth/boot-config",
                "/app/auth/tenants",
                "/app/auth/wx-mp/login",
                "/app/auth/wx-app/login",
                "/app/auth/apple/login",
                "/app/auth/sms/send",
                "/app/auth/sms/login",
                "/app/auth/mock/login",
                "/app/auth/app-version/check",
                "/app/auth/logout"
        );
        verify(registration).order(10);
    }

    @Test
    @DisplayName("TenantAvailabilityInterceptor 应当在 /app/** 路径下检查 app 体系并在租户失效时注销 app 会话抛 101005")
    void shouldLogoutAppSessionAndThrow101005WhenAppTenantUnavailable() {
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        when(tenantService.isTenantAvailable(2001L)).thenReturn(true);
        when(tenantService.isTenantAvailable(2002L)).thenReturn(false);

        SolidTenantProperties props = new SolidTenantProperties();
        props.setEnabled(true);
        TenantAvailabilityInterceptor interceptor = new TenantAvailabilityInterceptor(tenantService, props);

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getServletPath()).thenReturn("/app/member/profile");
        HttpServletResponse response = mock(HttpServletResponse.class);
        Object handler = new Object();

        try (MockedStatic<LoginHelper> loginHelper = Mockito.mockStatic(LoginHelper.class)) {
            loginHelper.when(() -> LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)).thenReturn(false);
            assertThat(interceptor.preHandle(request, response, handler)).isTrue();
            verifyNoInteractions(tenantService);

            loginHelper.when(() -> LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)).thenReturn(true);
            loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE)).thenReturn("0");
            assertThat(interceptor.preHandle(request, response, handler)).isTrue();

            loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE)).thenReturn("2001");
            assertThat(interceptor.preHandle(request, response, handler)).isTrue();
            loginHelper.verify(() -> LoginHelper.logout(anyString()), never());

            loginHelper.when(() -> LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE)).thenReturn("2002");
            assertThatThrownBy(() -> interceptor.preHandle(request, response, handler))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(SolidConstants.TENANT_UNAVAILABLE_CODE);
            loginHelper.verify(() -> LoginHelper.logout(SolidConstants.APP_LOGIN_TYPE));
            loginHelper.verify(() -> LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE), never());
        }
    }

    @Test
    @DisplayName("SolidSecurityAutoConfiguration 应当仅在对应 Remote*Service 存在时按需装配并优先覆盖底座默认实现")
    void shouldAutoConfigureSecurityBeansConditionallyAndOverrideFoundationDefaults() throws Exception {
        AutoConfiguration autoConfigAnno = SolidSecurityAutoConfiguration.class.getAnnotation(AutoConfiguration.class);
        assertThat(autoConfigAnno).isNotNull();
        assertThat(autoConfigAnno.before()).containsExactlyInAnyOrder(
                AtengWebAutoConfiguration.class,
                AtengSaTokenAutoConfiguration.class
        );
        ClassPathResource importsResource = new ClassPathResource(
                "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"
        );
        assertThat(importsResource.exists()).isTrue();
        assertThat(importsResource.getContentAsString(StandardCharsets.UTF_8).trim())
                .isEqualTo(SolidSecurityAutoConfiguration.class.getName());

        WebApplicationContextRunner webRunner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        SolidSecurityAutoConfiguration.class,
                        JacksonAutoConfiguration.class,
                        AtengWebAutoConfiguration.class
                ));

        // 1. 缺少 Remote*Service 时不强迫创建安全 Bean（保护极简切片测试，日志存储安全回退底座默认实现）
        webRunner.run(context -> {
            assertThat(context).doesNotHaveBean(SolidUserRolePermissionLoader.class);
            assertThat(context).doesNotHaveBean(TenantHeaderSwitchValidatorImpl.class);
            assertThat(context).doesNotHaveBean(TenantAvailabilityInterceptor.class);
            assertThat(context).doesNotHaveBean(SolidSecurityWebMvcConfigurer.class);
            assertThat(context).doesNotHaveBean(SolidOperateLogStorageProvider.class);
            assertThat(context).hasSingleBean(OperateLogStorageProvider.class);
        });

        // 2. 注入 3 个 Remote*Service 时应当精确装配且优先压过底座默认实现
        webRunner.withBean(RemotePermissionService.class, () -> mock(RemotePermissionService.class))
                .withBean(RemoteTenantService.class, () -> mock(RemoteTenantService.class))
                .withBean(RemoteAuditLogService.class, () -> mock(RemoteAuditLogService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(UserRolePermissionLoader.class);
                    assertThat(context.getBean(UserRolePermissionLoader.class))
                            .isInstanceOf(SolidUserRolePermissionLoader.class);

                    assertThat(context).hasSingleBean(TenantHeaderSwitchValidator.class);
                    assertThat(context.getBean(TenantHeaderSwitchValidator.class))
                            .isInstanceOf(TenantHeaderSwitchValidatorImpl.class);

                    assertThat(context).hasSingleBean(TenantAvailabilityInterceptor.class);
                    assertThat(context).hasSingleBean(SolidSecurityWebMvcConfigurer.class);

                    assertThat(context).hasSingleBean(OperateLogStorageProvider.class);
                    assertThat(context.getBean(OperateLogStorageProvider.class))
                            .isInstanceOf(SolidOperateLogStorageProvider.class);
                });

        // 3. 存在自定义 SPI Bean 时应当通过 @ConditionalOnMissingBean 让位
        UserRolePermissionLoader customLoader = mock(UserRolePermissionLoader.class);
        OperateLogStorageProvider customAuditProvider = mock(OperateLogStorageProvider.class);
        webRunner.withBean(RemotePermissionService.class, () -> mock(RemotePermissionService.class))
                .withBean(RemoteAuditLogService.class, () -> mock(RemoteAuditLogService.class))
                .withBean("customLoader", UserRolePermissionLoader.class, () -> customLoader)
                .withBean("customAuditProvider", OperateLogStorageProvider.class, () -> customAuditProvider)
                .run(context -> {
                    assertThat(context.getBean(UserRolePermissionLoader.class)).isSameAs(customLoader);
                    assertThat(context.getBean(OperateLogStorageProvider.class)).isSameAs(customAuditProvider);
                    assertThat(context).doesNotHaveBean(TenantAvailabilityInterceptor.class);
                });

        // 4. 非 Servlet Web 环境仅装配非 MVC 组件，跳过拦截器与 WebMvcConfigurer
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SolidSecurityAutoConfiguration.class))
                .withBean(RemoteTenantService.class, () -> mock(RemoteTenantService.class))
                .withBean(RemoteAuditLogService.class, () -> mock(RemoteAuditLogService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(TenantHeaderSwitchValidatorImpl.class);
                    assertThat(context).hasSingleBean(SolidOperateLogStorageProvider.class);
                    assertThat(context).doesNotHaveBean(TenantAvailabilityInterceptor.class);
                    assertThat(context).doesNotHaveBean(SolidSecurityWebMvcConfigurer.class);
                });
    }

    private static void assertInvalidSwitch(
            TenantHeaderSwitchValidatorImpl validator,
            String targetTenantId,
            boolean anonymous
    ) {
        assertThatThrownBy(() -> validator.validate(targetTenantId, "0", SolidConstants.ADMIN_LOGIN_TYPE, anonymous))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.INVALID_TENANT_SWITCH.getCode());
    }

    private static void assertAppAnonymousUnavailable(
            TenantHeaderSwitchValidatorImpl validator,
            String targetTenantId
    ) {
        assertThatThrownBy(() -> validator.validate(targetTenantId, null, SolidConstants.APP_LOGIN_TYPE, true))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException biz = (BusinessException) ex;
                    assertThat(biz.getCode()).isEqualTo(SolidConstants.TENANT_UNAVAILABLE_CODE);
                    assertThat(biz.getMsg()).isEqualTo(SolidConstants.TENANT_UNAVAILABLE_MSG);
                });
    }
}
