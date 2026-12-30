package io.github.atengk.solid.auth.service;

import cn.dev33.satoken.stp.StpLogic;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.auth.properties.SolidAuthProperties;
import io.github.atengk.solid.auth.request.AdminLoginRequest;
import io.github.atengk.solid.auth.request.UpdatePasswordRequest;
import io.github.atengk.solid.auth.vo.AdminLoginVO;
import io.github.atengk.solid.auth.vo.LoginConfigVO;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.auth.AuthChallengeContext;
import io.github.atengk.solid.common.spi.auth.AuthChallengeDecision;
import io.github.atengk.solid.common.spi.auth.AuthChallengeEvaluator;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.common.spi.auth.AuthPostAuthenticateHook;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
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

    @Test
    @DisplayName("二阶段挑战触发时应当短路发牌并跳过后置钩子且不写入成功/失败审计，二阶段 grantType 不应暴露于 loginConfig")
    @SuppressWarnings("unchecked")
    void shouldShortCircuitSessionAndHooksWhenAuthChallengeRequiredAndExcludeNonPrimaryGrantFromLoginConfig() {
        AuthGrantHandler socialHandler = new StubGrantHandler(SolidConstants.ADMIN_LOGIN_TYPE, "social");
        AuthGrantHandler mfaHandler = new AuthGrantHandler() {
            @Override
            public String getGrantType() {
                return "mfa";
            }

            @Override
            public boolean isPrimaryLoginGrant() {
                return false;
            }

            @Override
            public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
                return null;
            }
        };
        AuthenticatedPrincipal principal = AuthenticatedPrincipal.builder()
                .userId(101L)
                .tenantId(2001L)
                .tenantCode("T2001")
                .tenantName("租户A")
                .username("alice")
                .nickname("爱丽丝")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .roles(List.of("admin"))
                .build();
        AuthGrantHandler spyPasswordHandler = new AuthGrantHandler() {
            @Override
            public String getGrantType() {
                return "password";
            }

            @Override
            public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
                return principal;
            }
        };

        AuthChallengeEvaluator lowPriorityEvaluator = mock(AuthChallengeEvaluator.class, org.mockito.Mockito.withSettings()
                .extraInterfaces(Ordered.class));
        when(((Ordered) lowPriorityEvaluator).getOrder()).thenReturn(20);

        AuthChallengeEvaluator highPriorityEvaluator = mock(AuthChallengeEvaluator.class, org.mockito.Mockito.withSettings()
                .extraInterfaces(Ordered.class));
        when(((Ordered) highPriorityEvaluator).getOrder()).thenReturn(10);
        when(highPriorityEvaluator.evaluate(any())).thenReturn(AuthChallengeDecision.builder()
                .challengeRequired(true)
                .challengeType("mfa")
                .setupRequired(true)
                .challengeToken("mfa-challenge-secret-token")
                .availableMethods(List.of("totp"))
                .expireSeconds(600L)
                .build());

        AuthPostAuthenticateHook postHook = mock(AuthPostAuthenticateHook.class);
        AuthAuditSupport auditSupport = mock(AuthAuditSupport.class);
        TenantResolutionSupport tenantSupport = mock(TenantResolutionSupport.class);
        ExtensionCapabilityService capabilityService = mock(ExtensionCapabilityService.class);
        when(capabilityService.listBeforeLoginExtensions()).thenReturn(List.of());

        AuthService authService = new AuthService(
                List.of(spyPasswordHandler, socialHandler, mfaHandler),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                tenantSupport,
                auditSupport,
                capabilityService,
                List.of(postHook),
                List.of(lowPriorityEvaluator, highPriorityEvaluator)
        );

        assertThat(authService.getLoginConfig().getEnabledGrantTypes())
                .containsExactly("password", "social");

        AdminLoginRequest request = new AdminLoginRequest();
        request.setGrantType("password");
        request.setUsername("alice");
        request.setPassword("SecretPwd");
        request.setCaptchaCode("1234");
        request.setExtras(Map.of(
                "socialBindTicket", "bind-ticket-xyz",
                "otherTransientParam", "ignored"
        ));

        AdminLoginVO result = authService.login(request, "2001", "203.0.113.10", "JUnit");
        assertThat(result.isMfaRequired()).isTrue();
        assertThat(result.isMfaSetupRequired()).isTrue();
        assertThat(result.getMfaChallengeToken()).isEqualTo("mfa-challenge-secret-token");
        assertThat(result.getMfaMethods()).containsExactly("totp");
        assertThat(result.getMfaChallengeExpireSeconds()).isEqualTo(600L);
        assertThat(result.getMfaRecoveryCodes()).isNull();
        assertThat(result.getTokenValue()).isNull();
        assertThat(result.getTokenName()).isNull();
        assertThat(result.getExpireIn()).isZero();
        assertThat(result.toString())
                .doesNotContain("mfa-challenge-secret-token");

        ArgumentCaptor<AuthChallengeContext> contextCaptor = ArgumentCaptor.forClass(AuthChallengeContext.class);
        verify(highPriorityEvaluator).evaluate(contextCaptor.capture());
        assertThat(contextCaptor.getValue().getPreservedExtras())
                .containsExactly(Map.entry("socialBindTicket", "bind-ticket-xyz"));
        verify(lowPriorityEvaluator, never()).evaluate(any());
        verifyNoInteractions(postHook);
        verifyNoInteractions(auditSupport);
    }

    @Test
    @DisplayName("二阶段回流完成应当跳过挑战评估并合并 recoveredExtras 交由后置钩子消费，同时透传一次性恢复码与审计文案")
    @SuppressWarnings("unchecked")
    void shouldBypassChallengeEvaluatorsRecoverExtrasAndPropagateRecoveryCodesOnStageTwo() {
        AuthenticatedPrincipal stageTwoPrincipal = AuthenticatedPrincipal.builder()
                .userId(101L)
                .tenantId(2001L)
                .tenantCode("T2001")
                .tenantName("租户A")
                .username("alice")
                .nickname("爱丽丝")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .roles(List.of("admin"))
                .auditLoginSuccessMessage("MFA 强制首绑并通过验证登录成功")
                .sessionMetadata(Map.of("mfaRecoveryCodes", List.of("AAAAA-11111", "BBBBB-22222")))
                .build();

        AuthGrantHandler mfaHandler = new AuthGrantHandler() {
            @Override
            public String getGrantType() {
                return "mfa";
            }

            @Override
            public boolean isPrimaryLoginGrant() {
                return false;
            }

            @Override
            public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
                return stageTwoPrincipal;
            }

            @Override
            public Map<String, Object> resolveRecoveredExtras(AuthGrantCommand command, AuthenticatedPrincipal principal) {
                return Map.of("socialBindTicket", "restored-social-ticket");
            }
        };

        AuthChallengeEvaluator evaluator = mock(AuthChallengeEvaluator.class);
        AuthPostAuthenticateHook postHook = mock(AuthPostAuthenticateHook.class);
        AuthAuditSupport auditSupport = mock(AuthAuditSupport.class);

        AuthService authService = new AuthService(
                List.of(mfaHandler),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                mock(TenantResolutionSupport.class),
                auditSupport,
                mock(ExtensionCapabilityService.class),
                List.of(postHook),
                List.of(evaluator)
        );

        AdminLoginRequest request = new AdminLoginRequest();
        request.setGrantType("mfa");
        request.setExtras(Map.of("challengeToken", "tkt-1", "code", "123456"));

        StpLogic stpLogic = mock(StpLogic.class);
        when(stpLogic.getTokenName()).thenReturn("satoken-admin");
        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(stpLogic);
            mockedHelper.when(() -> LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("satoken-val");
            mockedHelper.when(() -> LoginHelper.getTokenTimeout(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(3600L);

            AdminLoginVO vo = authService.login(request, "2001", "127.0.0.1", "JUnit");
            assertThat(vo.isMfaRequired()).isFalse();
            assertThat(vo.getTokenValue()).isEqualTo("satoken-val");
            assertThat(vo.getMfaRecoveryCodes()).containsExactly("AAAAA-11111", "BBBBB-22222");
            assertThat(vo.toString()).doesNotContain("AAAAA-11111").doesNotContain("satoken-val");
        }

        verifyNoInteractions(evaluator);
        ArgumentCaptor<AuthGrantCommand> cmdCaptor = ArgumentCaptor.forClass(AuthGrantCommand.class);
        verify(postHook).afterAuthenticate(cmdCaptor.capture(), eq(stageTwoPrincipal));
        assertThat(cmdCaptor.getValue().getExtras())
                .containsEntry("socialBindTicket", "restored-social-ticket")
                .containsEntry("challengeToken", "tkt-1");
        verify(auditSupport).publishLoginSuccess(
                eq(stageTwoPrincipal),
                eq("MFA 强制首绑并通过验证登录成功"),
                eq("127.0.0.1"),
                eq("JUnit")
        );
    }

    @Test
    @DisplayName("AuthService#logout 应当在主会话注销与审计后按 Ordered 调用 AuthPostLogoutHook 并隔离异常")
    @SuppressWarnings("unchecked")
    void shouldInvokePostLogoutHooksInOrderAndIsolateExceptionsOnLogout() {
        List<String> sequence = new ArrayList<>();
        AuthPostLogoutHook firstHook = new OrderedLogoutHook(Ordered.HIGHEST_PRECEDENCE, (t, u, r) -> {
            sequence.add("hook1:" + t + ":" + u + ":" + r);
            throw new IllegalStateException("mock logout hook error");
        });
        AuthPostLogoutHook secondHook = new OrderedLogoutHook(Ordered.LOWEST_PRECEDENCE, (t, u, r) ->
                sequence.add("hook2:" + t + ":" + u + ":" + r));

        AuthAuditSupport auditSupport = mock(AuthAuditSupport.class);
        AuthService authService = new AuthService(
                List.of(new StubGrantHandler(SolidConstants.ADMIN_LOGIN_TYPE, "password")),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                mock(TenantResolutionSupport.class),
                auditSupport,
                mock(ExtensionCapabilityService.class),
                List.of(),
                List.of(),
                List.of(secondHook, firstHook)
        );

        LoginUser loginUser = LoginUser.builder()
                .userId("301")
                .tenantId("2001")
                .userAccount("alice")
                .build();

        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(loginUser);
            mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(301L);

            authService.logout("127.0.0.1", "JUnit");

            mockedHelper.verify(() -> LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE));
        }

        verify(auditSupport).publishLogoutSuccess(2001L, 301L, "alice", "127.0.0.1", "JUnit");
        assertThat(sequence).containsExactly(
                "hook1:2001:301:" + AuthLogoutReasons.USER_LOGOUT,
                "hook2:2001:301:" + AuthLogoutReasons.USER_LOGOUT
        );
    }

    @Test
    @DisplayName("多设备请求头 Fail-Closed 校验、DESKTOP 独立长会话参数注入与 SolidAuthProperties 边界守卫")
    @SuppressWarnings("unchecked")
    void shouldValidateDeviceHeadersAndIssueDesktopLongSessionParameters() {
        SolidAuthProperties properties = new SolidAuthProperties();
        properties.setDesktopSessionTimeout(Duration.ofDays(14));
        properties.setDesktopSessionActiveTimeout(Duration.ofHours(12));
        properties.afterPropertiesSet();

        AuthenticatedPrincipal principal = AuthenticatedPrincipal.builder()
                .userId(101L)
                .tenantId(2001L)
                .tenantCode("T2001")
                .tenantName("租户A")
                .username("alice")
                .nickname("爱丽丝")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .roles(List.of("admin"))
                .build();
        AuthGrantHandler passwordHandler = new AuthGrantHandler() {
            @Override
            public String getGrantType() {
                return "password";
            }

            @Override
            public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
                return principal;
            }
        };
        AuthService authService = new AuthService(
                List.of(passwordHandler),
                properties,
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                mock(TenantResolutionSupport.class),
                mock(AuthAuditSupport.class),
                mock(ExtensionCapabilityService.class),
                List.of()
        );

        AdminLoginRequest req = new AdminLoginRequest();
        req.setGrantType("password");
        req.setUsername("alice");
        req.setPassword("Ateng@123");

        // 1. 非法设备类型 / DESKTOP 缺或非法 X-Device-Id / WEB 非法 X-Device-Id 均应返回 400
        assertThatThrownBy(() -> authService.login(req, null, "MOBILE", "desk-00000001", "127.0.0.1", "JUnit"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonResultCode.BAD_REQUEST.getCode());
        assertThatThrownBy(() -> authService.login(req, null, "DESKTOP", null, "127.0.0.1", "JUnit"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonResultCode.BAD_REQUEST.getCode());
        assertThatThrownBy(() -> authService.login(req, null, "DESKTOP", "short", "127.0.0.1", "JUnit"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonResultCode.BAD_REQUEST.getCode());
        assertThatThrownBy(() -> authService.login(req, null, "WEB", "bad device!", "127.0.0.1", "JUnit"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonResultCode.BAD_REQUEST.getCode());

        // 2. 合法 DESKTOP 登录应向 SaLoginParameter 写入 deviceType/deviceId 与独立长会话 TTL
        StpLogic stpLogic = mock(StpLogic.class);
        when(stpLogic.getTokenName()).thenReturn("satoken-admin");
        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(stpLogic);
            mockedHelper.when(() -> LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("desk-tok");
            mockedHelper.when(() -> LoginHelper.getTokenTimeout(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(1209600L);

            AdminLoginVO vo = authService.login(
                    req, "2001", " desktop ", "mac-mini:01_dev.01", "127.0.0.1", "JUnit"
            );
            assertThat(vo.getTokenValue()).isEqualTo("desk-tok");

            ArgumentCaptor<SaLoginParameter> paramCaptor = ArgumentCaptor.forClass(SaLoginParameter.class);
            mockedHelper.verify(() -> LoginHelper.login(
                    eq(SolidConstants.ADMIN_LOGIN_TYPE),
                    any(LoginUser.class),
                    paramCaptor.capture()
            ));
            SaLoginParameter captured = paramCaptor.getValue();
            assertThat(captured.getDeviceType()).isEqualTo(SolidConstants.CLIENT_DEVICE_DESKTOP);
            assertThat(captured.getDeviceId()).isEqualTo("mac-mini:01_dev.01");
            assertThat(captured.getTimeout()).isEqualTo(Duration.ofDays(14).getSeconds());
            assertThat(captured.getActiveTimeout()).isEqualTo(Duration.ofHours(12).getSeconds());
        }

        // 3. SolidAuthProperties 非法配置 Fail-Fast
        SolidAuthProperties invalidProps = new SolidAuthProperties();
        invalidProps.setDesktopSessionTimeout(Duration.ZERO);
        assertThatThrownBy(invalidProps::afterPropertiesSet).isInstanceOf(IllegalStateException.class);
        SolidAuthProperties zeroActiveProps = new SolidAuthProperties();
        zeroActiveProps.setDesktopSessionActiveTimeout(Duration.ZERO);
        assertThatThrownBy(zeroActiveProps::afterPropertiesSet).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("多端并存时单端 logout 不应触发 AuthPostLogoutHook，仅末会话退出触发")
    @SuppressWarnings("unchecked")
    void shouldSkipPostLogoutHooksWhenOtherAdminSessionsRemainActive() {
        List<String> triggered = new ArrayList<>();
        AuthService authService = new AuthService(
                List.of(new StubGrantHandler(SolidConstants.ADMIN_LOGIN_TYPE, "password")),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                mock(TenantResolutionSupport.class),
                mock(AuthAuditSupport.class),
                mock(ExtensionCapabilityService.class),
                List.of(),
                List.of(),
                List.of((t, u, r) -> triggered.add(t + ":" + u + ":" + r))
        );

        StpLogic stpLogic = mock(StpLogic.class);
        when(stpLogic.getTokenValueListByLoginId("2001:301")).thenReturn(List.of("remaining-web-token"));
        LoginUser loginUser = LoginUser.builder().userId("301").tenantId("2001").userAccount("alice").build();

        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(loginUser);
            mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(301L);
            mockedHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(stpLogic);
            mockedHelper.when(() -> LoginHelper.buildCompositeLoginId("2001", "301")).thenReturn("2001:301");

            authService.logout("127.0.0.1", "JUnit");
        }
        assertThat(triggered).isEmpty();

        when(stpLogic.getTokenValueListByLoginId("2001:301")).thenReturn(List.of());
        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(loginUser);
            mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(301L);
            mockedHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(stpLogic);
            mockedHelper.when(() -> LoginHelper.buildCompositeLoginId("2001", "301")).thenReturn("2001:301");

            authService.logout("127.0.0.1", "JUnit");
        }
        assertThat(triggered).containsExactly("2001:301:" + AuthLogoutReasons.USER_LOGOUT);
    }

    @Test
    @DisplayName("ProfileService#updatePassword 全端强退后应当无条件按 Ordered 触发 AuthPostLogoutHook(PASSWORD_RESET) 并隔离异常")
    void shouldInvokePostLogoutHooksOnSelfPasswordUpdate() {
        RemoteUserService remoteUserService = mock(RemoteUserService.class);
        AdminAuthUserDTO authUser = AdminAuthUserDTO.builder()
                .userId(301L)
                .tenantId(2001L)
                .username("alice")
                .passwordHash(PasswordUtil.hash("Ateng@Old2026"))
                .build();
        when(remoteUserService.getAuthUserById(2001L, 301L)).thenReturn(authUser);

        List<String> sequence = new ArrayList<>();
        AuthPostLogoutHook firstHook = new OrderedLogoutHook(Ordered.HIGHEST_PRECEDENCE, (t, u, r) -> {
            sequence.add("h1:" + t + ":" + u + ":" + r);
            throw new IllegalStateException("isolated hook error");
        });
        AuthPostLogoutHook secondHook = new OrderedLogoutHook(Ordered.LOWEST_PRECEDENCE, (t, u, r) ->
                sequence.add("h2:" + t + ":" + u + ":" + r));

        ProfileService profileService = new ProfileService(remoteUserService, List.of(secondHook, firstHook));

        UpdatePasswordRequest request = new UpdatePasswordRequest();
        request.setOldPassword("Ateng@Old2026");
        request.setNewPassword("Ateng@New2026!");

        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(301L);
            mockedHelper.when(() -> LoginHelper.buildCompositeLoginId("2001", "301")).thenReturn("2001:301");

            profileService.updatePassword(request);

            mockedHelper.verify(() -> LoginHelper.logoutByLoginType(SolidConstants.ADMIN_LOGIN_TYPE, "2001:301"));
        }

        assertThat(sequence).containsExactly(
                "h1:2001:301:" + AuthLogoutReasons.PASSWORD_RESET,
                "h2:2001:301:" + AuthLogoutReasons.PASSWORD_RESET
        );
    }

    private record OrderedLogoutHook(int order, AuthPostLogoutHook delegate) implements AuthPostLogoutHook, Ordered {
        @Override
        public int getOrder() {
            return order;
        }

        @Override
        public void afterLogout(Long ownerTenantId, Long userId, String reason) {
            delegate.afterLogout(ownerTenantId, userId, reason);
        }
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
