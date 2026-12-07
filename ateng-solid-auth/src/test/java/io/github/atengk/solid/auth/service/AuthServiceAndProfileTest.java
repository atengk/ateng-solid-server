package io.github.atengk.solid.auth.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.auth.properties.SolidAuthProperties;
import io.github.atengk.solid.auth.request.AdminLoginRequest;
import io.github.atengk.solid.auth.request.UpdatePasswordRequest;
import io.github.atengk.solid.auth.vo.LoginConfigVO;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthPostAuthenticateHook;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link AuthService} 复合授权路由与 {@link ProfileService} 改密边界 Layer 1 单元测试。
 *
 * @author Ateng
 * @since 2026-11-27
 */
class AuthServiceAndProfileTest {

    @Test
    @DisplayName("存在重复 (loginType, grantType) 的 AuthGrantHandler 时 AuthService 构造应当 Fail-Fast 抛出 IllegalStateException")
    @SuppressWarnings("unchecked")
    void shouldFailFastWhenDuplicateAuthGrantHandlersRegistered() {
        AuthGrantHandler first = new StubGrantHandler(SolidConstants.ADMIN_LOGIN_TYPE, "password");
        AuthGrantHandler duplicate = new StubGrantHandler(SolidConstants.ADMIN_LOGIN_TYPE, "password");

        assertThatThrownBy(() -> new AuthService(
                List.of(first, duplicate),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                mock(TenantResolutionSupport.class),
                mock(AuthAuditSupport.class),
                mock(ExtensionCapabilityService.class),
                List.of()
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("password");
    }

    @Test
    @DisplayName("不同 loginType 允许复用同名 grantType 且 loginConfig 仅暴露管理端授权模式")
    @SuppressWarnings("unchecked")
    void shouldAllowSameGrantTypeAcrossDifferentLoginTypesAndIsolateAdminLoginConfig() {
        AuthGrantHandler adminPassword = new StubGrantHandler(SolidConstants.ADMIN_LOGIN_TYPE, "password");
        AuthGrantHandler appPassword = new StubGrantHandler("app", "password");
        AuthGrantHandler appOtp = new StubGrantHandler("app", "sms");
        TenantResolutionSupport tenantSupport = mock(TenantResolutionSupport.class);
        when(tenantSupport.isMultiTenantEnabled()).thenReturn(true);
        ExtensionCapabilityService capabilityService = mock(ExtensionCapabilityService.class);
        when(capabilityService.listBeforeLoginExtensions()).thenReturn(List.of());

        AuthService authService = new AuthService(
                List.of(adminPassword, appPassword, appOtp),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                tenantSupport,
                mock(AuthAuditSupport.class),
                capabilityService,
                List.of()
        );

        LoginConfigVO config = authService.getLoginConfig();
        assertThat(config.isTenantEnabled()).isTrue();
        assertThat(config.isCaptchaEnabled()).isTrue();
        assertThat(config.getEnabledGrantTypes()).containsExactly("password");
        assertThat(config.getLoginExtensions()).isEmpty();
    }

    @Test
    @DisplayName("ProfileService#updatePassword 新旧密码相同时应当抛出 100001 且不触发远端用户查询")
    void shouldRejectUpdatePasswordWhenNewMatchesOld() {
        RemoteUserService remoteUserService = mock(RemoteUserService.class);
        ProfileService profileService = new ProfileService(remoteUserService);

        UpdatePasswordRequest request = new UpdatePasswordRequest();
        request.setOldPassword("Ateng@Old2026");
        request.setNewPassword("Ateng@Old2026");

        assertThatThrownBy(() -> profileService.updatePassword(request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.PARAM_INVALID.getCode());

        verifyNoInteractions(remoteUserService);
    }

    @Test
    @DisplayName("AuthPostAuthenticateHook 应当按 Ordered 升序执行并在异常时阻断发牌、记录脱敏失败审计且屏蔽敏感日志")
    @SuppressWarnings("unchecked")
    void shouldRunPostHooksInOrderBlockOnFailureAndIsolateTenantHeaderFromExtras() {
        AuthenticatedPrincipal principal = AuthenticatedPrincipal.builder()
                .userId(101L)
                .tenantId(2001L)
                .tenantCode("T2001")
                .tenantName("租户A")
                .username("alice")
                .nickname("爱丽丝")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .roles(List.of("tenant_admin"))
                .build();

        AuthGrantHandler otpStubHandler = new AuthGrantHandler() {
            @Override
            public String getGrantType() {
                return "sms";
            }

            @Override
            public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
                assertThat(command.getTenantIdHeader()).isEqualTo("2001");
                assertThat(command.getExtras().get("target")).isEqualTo("13800138000");
                assertThat(command.toString()).doesNotContain("123456").doesNotContain("SecretPwd");
                return principal;
            }

            @Override
            public String resolveAuditUsername(AuthGrantCommand command) {
                return "sms:138****8000";
            }

            @Override
            public String resolveLoginSuccessMessage() {
                return "短信验证码登录成功";
            }
        };

        AuthPostAuthenticateHook secondHook = mock(AuthPostAuthenticateHook.class, org.mockito.Mockito.withSettings()
                .extraInterfaces(Ordered.class));
        when(((Ordered) secondHook).getOrder()).thenReturn(20);
        org.mockito.Mockito.doThrow(new BusinessException(CommonResultCode.BAD_REQUEST, "绑定票据已失效"))
                .when(secondHook).afterAuthenticate(any(), any());

        AuthPostAuthenticateHook firstHook = mock(AuthPostAuthenticateHook.class, org.mockito.Mockito.withSettings()
                .extraInterfaces(Ordered.class));
        when(((Ordered) firstHook).getOrder()).thenReturn(10);

        AuthAuditSupport auditSupport = mock(AuthAuditSupport.class);
        AuthService authService = new AuthService(
                List.of(otpStubHandler),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                mock(TenantResolutionSupport.class),
                auditSupport,
                mock(ExtensionCapabilityService.class),
                List.of(secondHook, firstHook)
        );

        AdminLoginRequest request = new AdminLoginRequest();
        request.setGrantType("sms");
        request.setPassword("SecretPwd");
        request.setExtras(Map.of(
                "tenantIdHeader", "9999",
                "target", "13800138000",
                "code", "123456"
        ));
        assertThat(request.toString()).doesNotContain("SecretPwd").doesNotContain("123456");

        assertThatThrownBy(() -> authService.login(request, "2001", "203.0.113.10", "JUnit"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("绑定票据已失效");

        InOrder order = inOrder(firstHook, secondHook);
        order.verify(firstHook).afterAuthenticate(any(), eq(principal));
        order.verify(secondHook).afterAuthenticate(any(), eq(principal));

        verify(auditSupport).publishLoginFailure(any(), eq("sms:138****8000"), any(BusinessException.class));
        verify(auditSupport, never()).publishLoginSuccess(any(), any(), any(), any());
    }

    @Test
    @DisplayName("AdminLoginRequest.extras 超出条目或长度限制时 AuthService 应当拒绝 400")
    @SuppressWarnings("unchecked")
    void shouldRejectOversizedExtrasMap() {
        AuthGrantHandler handler = new StubGrantHandler(SolidConstants.ADMIN_LOGIN_TYPE, "sms");
        AuthService authService = new AuthService(
                List.of(handler),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                mock(TenantResolutionSupport.class),
                mock(AuthAuditSupport.class),
                mock(ExtensionCapabilityService.class),
                List.of()
        );

        Map<String, String> tooManyExtras = new LinkedHashMap<>();
        for (int i = 0; i < 17; i++) {
            tooManyExtras.put("k" + i, "v");
        }
        AdminLoginRequest request = new AdminLoginRequest();
        request.setGrantType("sms");
        request.setExtras(tooManyExtras);

        assertThatThrownBy(() -> authService.login(request, null, "127.0.0.1", "JUnit"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonResultCode.BAD_REQUEST.getCode());
    }

    private record StubGrantHandler(String loginType, String grantType) implements AuthGrantHandler {

        @Override
        public String getLoginType() {
            return loginType;
        }

        @Override
        public String getGrantType() {
            return grantType;
        }

        @Override
        public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
            return null;
        }
    }
}
