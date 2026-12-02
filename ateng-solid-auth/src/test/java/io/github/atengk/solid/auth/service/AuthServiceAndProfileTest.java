package io.github.atengk.solid.auth.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.auth.properties.SolidAuthProperties;
import io.github.atengk.solid.auth.request.UpdatePasswordRequest;
import io.github.atengk.solid.auth.vo.LoginConfigVO;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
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
                mock(ExtensionCapabilityService.class)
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
                capabilityService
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
