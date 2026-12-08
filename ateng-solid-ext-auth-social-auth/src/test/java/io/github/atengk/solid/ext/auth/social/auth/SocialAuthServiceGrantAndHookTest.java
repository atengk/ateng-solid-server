package io.github.atengk.solid.ext.auth.social.auth;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.social.exception.SocialHttpException;
import io.github.atengk.boot.social.exception.SocialSnapshotUserException;
import io.github.atengk.boot.social.model.SocialCallback;
import io.github.atengk.boot.social.model.SocialExchangeResult;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.boot.social.model.StateContext;
import io.github.atengk.boot.social.state.SocialStateStore;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.common.spi.auth.LoginLockedException;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.ext.auth.social.api.command.BindSocialAccountCommand;
import io.github.atengk.solid.ext.auth.social.api.command.TouchSocialLoginCommand;
import io.github.atengk.solid.ext.auth.social.api.dto.SocialBindingDTO;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.ext.auth.social.api.service.RemoteSocialBindingService;
import io.github.atengk.solid.ext.auth.social.auth.grant.SocialAuthGrantHandler;
import io.github.atengk.solid.ext.auth.social.auth.hook.SocialBindPostAuthenticateHook;
import io.github.atengk.solid.ext.auth.social.auth.properties.SolidExtAuthSocialProperties;
import io.github.atengk.solid.ext.auth.social.auth.request.SocialAuthorizeRequest;
import io.github.atengk.solid.ext.auth.social.auth.request.SocialCallbackRequest;
import io.github.atengk.solid.ext.auth.social.auth.service.ExtAuthSocialService;
import io.github.atengk.solid.ext.auth.social.auth.store.InMemorySocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialBindTicketPayload;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialLoginTicketPayload;
import io.github.atengk.solid.ext.auth.social.auth.support.SocialIdentityNormalizer;
import io.github.atengk.solid.ext.auth.social.auth.support.SocialRedirectOriginValidator;
import io.github.atengk.solid.ext.auth.social.auth.vo.SocialAuthorizeVO;
import io.github.atengk.solid.ext.auth.social.auth.vo.SocialCallbackVO;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 覆盖 {@link ExtAuthSocialService}、{@link SocialAuthGrantHandler} 与 {@link SocialBindPostAuthenticateHook}
 * 全链路业务分支、安全阻断（{@code 113001 ~ 113012} / {@code 101003} / {@code 101004}）及脱敏审计口径单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class SocialAuthServiceGrantAndHookTest {

    @Test
    @DisplayName("authorize 与 callback 应当严格执行 Origin 校验、ownerTenantId 锁定、四态分流与异常脱敏映射")
    void shouldHandleAuthorizeAndCallbackFourStatesAndErrorMappings() {
        SolidExtAuthSocialProperties props = enabledGithubProps();
        AuthKernelSupport kernelSupport = mock(AuthKernelSupport.class);
        InMemorySocialTicketStore ticketStore = new InMemorySocialTicketStore();
        SocialAuthTemplate authTemplate = mock(SocialAuthTemplate.class);
        SocialStateStore stateStore = mock(SocialStateStore.class);
        RemoteSocialBindingService bindingService = mock(RemoteSocialBindingService.class);

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("socialAuthTemplate", authTemplate);
        beanFactory.addBean("socialStateStore", stateStore);
        beanFactory.addBean("remoteSocialBindingService", bindingService);

        ExtAuthSocialService service = new ExtAuthSocialService(
                props,
                kernelSupport,
                ticketStore,
                new SocialIdentityNormalizer(),
                new SocialRedirectOriginValidator(),
                beanFactory.getBeanProvider(SocialAuthTemplate.class),
                beanFactory.getBeanProvider(SocialStateStore.class),
                beanFactory.getBeanProvider(RemoteSocialBindingService.class)
        );

        // 1. 非白名单回调地址 / 非法回跳路径 -> 113003
        SocialAuthorizeRequest badOriginReq = new SocialAuthorizeRequest();
        badOriginReq.setProviderKey("github");
        badOriginReq.setRedirectUri("https://evil.example.org/auth/social/callback");
        assertThatThrownBy(() -> service.authorize(badOriginReq, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID.getCode());

        SocialAuthorizeRequest badPostRedirectReq = new SocialAuthorizeRequest();
        badPostRedirectReq.setProviderKey("github");
        badPostRedirectReq.setRedirectUri("http://localhost:28000/auth/social/callback");
        badPostRedirectReq.setPostLoginRedirect("//evil.com/phish");
        assertThatThrownBy(() -> service.authorize(badPostRedirectReq, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID.getCode());

        // 2. mode=bind 未登录抛 401；已登录（即使超管观察态传 X-Tenant-Id: 2001）仍锁定 ownerTenantId=0
        SocialAuthorizeRequest bindReq = new SocialAuthorizeRequest();
        bindReq.setProviderKey("github");
        bindReq.setMode("bind");
        bindReq.setTenantCode("tenant_fake");
        bindReq.setRedirectUri("http://localhost:28000/auth/social/callback");
        bindReq.setPostLoginRedirect("/profile?tab=social");

        when(authTemplate.getAuthorizeUrl(eq("github"), any(StateContext.class)))
                .thenReturn("https://github.com/login/oauth/authorize?state=st-bind-1");

        try (MockedStatic<LoginHelper> loginHelper = Mockito.mockStatic(LoginHelper.class)) {
            loginHelper.when(() -> LoginHelper.isLogin("admin")).thenReturn(false);
            assertThatThrownBy(() -> service.authorize(bindReq, "2001"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(401);

            loginHelper.when(() -> LoginHelper.isLogin("admin")).thenReturn(true);
            loginHelper.when(() -> LoginHelper.getUserIdAsLong("admin")).thenReturn(88L);
            loginHelper.when(() -> LoginHelper.getTenantId("admin")).thenReturn("0");
            SocialAuthorizeVO authVo = service.authorize(bindReq, "2001");
            assertThat(authVo.getAuthorizeUrl()).contains("st-bind-1");

            ArgumentCaptor<StateContext> stateCaptor = ArgumentCaptor.forClass(StateContext.class);
            verify(authTemplate).getAuthorizeUrl(eq("github"), stateCaptor.capture());
            assertThat(stateCaptor.getValue().getTenantId()).isEqualTo("0");
            assertThat(stateCaptor.getValue().getExtraParams()).containsEntry("ownerTenantId", "0");
            assertThat(stateCaptor.getValue().getExtraParams()).containsEntry("initiatorUserId", "88");
            assertThat(stateCaptor.getValue().getCallbackRedirectUri())
                    .isEqualTo("http://localhost:28000/auth/social/callback");
        }

        // 3. callback: CANCELLED / state Redis Fail-Closed 113010 / 上游异常脱敏 113011 / 快照 113012
        StateContext loginState = StateContext.builder()
                .appKey("github")
                .tenantId("2001")
                .extraParams(Map.of(
                        "mode", "login",
                        "tenantId", "2001",
                        "tenantCode", "tenant_a",
                        "postLoginRedirect", "/dashboard"
                ))
                .build();
        when(stateStore.get("st-cancel")).thenReturn(loginState);
        when(stateStore.consume("st-cancel")).thenReturn(loginState);
        SocialCallbackRequest cancelReq = new SocialCallbackRequest();
        cancelReq.setState("st-cancel");
        cancelReq.setError("access_denied");
        SocialCallbackVO cancelVo = service.callback(cancelReq);
        assertThat(cancelVo.getStatus()).isEqualTo("CANCELLED");
        assertThat(cancelVo.getMode()).isEqualTo("login");
        assertThat(cancelVo.getPostLoginRedirect()).isEqualTo("/dashboard");

        when(stateStore.get("st-redis-err")).thenThrow(new DataAccessResourceFailureException("Redis down"));
        SocialCallbackRequest redisErrReq = new SocialCallbackRequest();
        redisErrReq.setState("st-redis-err");
        redisErrReq.setCode("c1");
        assertThatThrownBy(() -> service.callback(redisErrReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE.getCode());

        when(stateStore.get("st-secret-err")).thenReturn(loginState);
        when(authTemplate.exchangeUser(eq("github"), any(SocialCallback.class)))
                .thenThrow(new SocialHttpException("client_secret=super-raw-secret leaked"));
        SocialCallbackRequest httpErrReq = new SocialCallbackRequest();
        httpErrReq.setState("st-secret-err");
        httpErrReq.setCode("c2");
        assertThatThrownBy(() -> service.callback(httpErrReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException biz = (BusinessException) ex;
                    assertThat(biz.getCode()).isEqualTo(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED.getCode());
                    assertThat(biz.getMsg()).doesNotContain("super-raw-secret");
                });

        when(stateStore.get("st-snap")).thenReturn(loginState);
        when(authTemplate.exchangeUser(eq("github"), any(SocialCallback.class)))
                .thenThrow(new SocialSnapshotUserException("snapshot"));
        SocialCallbackRequest snapReq = new SocialCallbackRequest();
        snapReq.setState("st-snap");
        snapReq.setCode("c3");
        assertThatThrownBy(() -> service.callback(snapReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_SNAPSHOT_USER_REJECTED.getCode());

        // 4. callback: BIND_REQUIRED & LOGIN_READY & mode=bind 主体切换阻断 113009
        when(stateStore.get("st-login-1")).thenReturn(loginState);
        SocialUser ghUser = SocialUser.builder()
                .provider("GITHUB")
                .providerUserId("10086")
                .username("octocat")
                .nickname("Octo")
                .avatar("https://cdn.example.com/gh.png")
                .build();
        when(authTemplate.exchangeUser(eq("github"), any(SocialCallback.class))).thenReturn(
                SocialExchangeResult.builder().appKey("github").socialUser(ghUser).stateContext(loginState).build()
        );
        when(bindingService.findByIdentity(2001L, "github", "", "10086")).thenReturn(null);
        SocialCallbackRequest loginReq = new SocialCallbackRequest();
        loginReq.setState("st-login-1");
        loginReq.setCode("c4");
        SocialCallbackVO bindRequiredVo = service.callback(loginReq);
        assertThat(bindRequiredVo.getStatus()).isEqualTo("BIND_REQUIRED");
        assertThat(bindRequiredVo.getBindTicket()).isNotBlank();
        assertThat(bindRequiredVo.getTenantCode()).isEqualTo("tenant_a");

        when(bindingService.findByIdentity(2001L, "github", "", "10086"))
                .thenReturn(SocialBindingDTO.builder().id(99L).tenantId(2001L).userId(777L).build());
        SocialCallbackVO loginReadyVo = service.callback(loginReq);
        assertThat(loginReadyVo.getStatus()).isEqualTo("LOGIN_READY");
        assertThat(loginReadyVo.getLoginTicket()).isNotBlank();

        StateContext bindState = StateContext.builder()
                .appKey("github")
                .tenantId("0")
                .extraParams(Map.of("mode", "bind", "ownerTenantId", "0", "initiatorUserId", "88"))
                .build();
        when(stateStore.get("st-bind-mismatch")).thenReturn(bindState);
        when(authTemplate.exchangeUser(eq("github"), any(SocialCallback.class))).thenReturn(
                SocialExchangeResult.builder().appKey("github").socialUser(ghUser).stateContext(bindState).build()
        );
        try (MockedStatic<LoginHelper> loginHelper = Mockito.mockStatic(LoginHelper.class)) {
            loginHelper.when(() -> LoginHelper.isLogin("admin")).thenReturn(true);
            loginHelper.when(() -> LoginHelper.getUserIdAsLong("admin")).thenReturn(99L);
            loginHelper.when(() -> LoginHelper.getTenantId("admin")).thenReturn("0");
            SocialCallbackRequest mismatchReq = new SocialCallbackRequest();
            mismatchReq.setState("st-bind-mismatch");
            mismatchReq.setCode("c5");
            assertThatThrownBy(() -> service.callback(mismatchReq))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtAuthSocialResultCode.SOCIAL_BIND_PRINCIPAL_MISMATCH.getCode());
        }
    }

    @Test
    @DisplayName("SocialAuthGrantHandler 应当严格校验直登票据、停用用户、防爆破通道锁并容错快照更新")
    void shouldVerifyGrantHandlerChecksAuditUsernameAndSnapshotFaultTolerance() {
        AuthKernelSupport kernel = mock(AuthKernelSupport.class);
        InMemorySocialTicketStore ticketStore = new InMemorySocialTicketStore();
        RemoteUserService userService = mock(RemoteUserService.class);
        RemotePermissionService permissionService = mock(RemotePermissionService.class);
        RemoteSocialBindingService bindingService = mock(RemoteSocialBindingService.class);

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("remoteSocialBindingService", bindingService);

        SocialAuthGrantHandler handler = new SocialAuthGrantHandler(
                kernel, ticketStore, userService, permissionService, beanFactory.getBeanProvider(RemoteSocialBindingService.class)
        );
        assertThat(handler.getGrantType()).isEqualTo("social");
        assertThat(handler.resolveLoginSuccessMessage()).isEqualTo("社交账号登录成功");

        when(kernel.isMultiTenantEnabled()).thenReturn(true);
        when(kernel.resolveAvailableTenant(eq("tenant_a"), any()))
                .thenReturn(new ResolvedAuthTenant(2001L, "tenant_a", "租户A"));
        when(kernel.resolveAvailableTenant(eq("tenant_b"), any()))
                .thenReturn(new ResolvedAuthTenant(2002L, "tenant_b", "租户B"));

        // 1. 多租户冲突 -> 113005
        String conflictTicket = issueLoginTicket(ticketStore, 2001L, "tenant_a", 10L);
        AuthGrantCommand conflictCmd = AuthGrantCommand.builder()
                .grantType("social")
                .tenantCode("tenant_b")
                .extras(Map.of("ticket", conflictTicket))
                .build();
        assertThatThrownBy(() -> handler.authenticate(conflictCmd))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID.getCode());
        assertThat(handler.resolveAuditUsername(conflictCmd)).startsWith("social:github:");

        // 2. 通道锁定 -> 101004
        String lockedTicket = issueLoginTicket(ticketStore, 2001L, "tenant_a", 10L);
        doThrow(new LoginLockedException(LoginLockedException.LOCK_TYPE_ACCOUNT, 300L))
                .when(kernel).assertNotLocked(2001L, "admin", "social:github:gh_123456", "127.0.0.1");
        assertThatThrownBy(() -> handler.authenticate(AuthGrantCommand.builder()
                .grantType("social").loginType("admin").clientIp("127.0.0.1")
                .extras(Map.of("ticket", lockedTicket)).build()))
                .isInstanceOf(LoginLockedException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(SolidConstants.LOGIN_LOCKED_CODE);

        // 3. 停用用户 -> 101003
        Mockito.reset(kernel);
        when(kernel.isMultiTenantEnabled()).thenReturn(true);
        when(kernel.resolveAvailableTenant(eq("tenant_a"), any()))
                .thenReturn(new ResolvedAuthTenant(2001L, "tenant_a", "租户A"));
        when(userService.getAuthUserById(2001L, 10L)).thenReturn(AdminAuthUserDTO.builder()
                .userId(10L).tenantId(2001L).username("alice").status(CommonStatusEnum.DISABLED.getCode()).build());
        String disabledTicket = issueLoginTicket(ticketStore, 2001L, "tenant_a", 10L);
        assertThatThrownBy(() -> handler.authenticate(AuthGrantCommand.builder()
                .grantType("social").loginType("admin").extras(Map.of("ticket", disabledTicket)).build()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(SolidConstants.ACCOUNT_DISABLED_CODE);

        // 4. 正常直登 + 快照刷新故障容错
        when(userService.getAuthUserById(2001L, 10L)).thenReturn(AdminAuthUserDTO.builder()
                .userId(10L).tenantId(2001L).username("alice").nickname("Alice")
                .status(CommonStatusEnum.NORMAL.getCode()).build());
        when(bindingService.findByIdentity(2001L, "github", "", "gh_123456"))
                .thenReturn(SocialBindingDTO.builder().id(555L).tenantId(2001L).userId(10L).build());
        when(permissionService.getRoleKeysByUserId(2001L, 10L)).thenReturn(List.of("admin"));
        doThrow(new RuntimeException("non-fatal snapshot error"))
                .when(bindingService).touchLoginSnapshot(any(TouchSocialLoginCommand.class));

        String okTicket = issueLoginTicket(ticketStore, 2001L, "tenant_a", 10L);
        AuthenticatedPrincipal principal = handler.authenticate(AuthGrantCommand.builder()
                .grantType("social").loginType("admin").extras(Map.of("ticket", okTicket)).build());
        assertThat(principal.getUserId()).isEqualTo(10L);
        assertThat(principal.getRoles()).containsExactly("admin");
    }

    @Test
    @DisplayName("SocialBindPostAuthenticateHook 应当禁止 social 链式绑定、拦截跨租户并透传 113006/113007")
    void shouldEnforceBindHookInvariantsAndConflictPropagation() {
        AuthKernelSupport kernel = mock(AuthKernelSupport.class);
        InMemorySocialTicketStore ticketStore = new InMemorySocialTicketStore();
        RemoteSocialBindingService bindingService = mock(RemoteSocialBindingService.class);

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("remoteSocialBindingService", bindingService);

        SocialBindPostAuthenticateHook hook = new SocialBindPostAuthenticateHook(
                kernel, ticketStore, beanFactory.getBeanProvider(RemoteSocialBindingService.class)
        );
        AuthenticatedPrincipal principal = AuthenticatedPrincipal.builder()
                .userId(10L).tenantId(2001L).tenantCode("tenant_a").username("alice").loginType("admin").build();

        // 1. 无 socialBindTicket 直接放行
        hook.afterAuthenticate(AuthGrantCommand.builder().grantType("password").build(), principal);
        verifyNoInteractions(bindingService);

        // 2. grantType=social 禁链式绑定且不消耗他人绑定票据
        String bindTicket = issueBindTicket(ticketStore, 2001L, "tenant_a");
        assertThatThrownBy(() -> hook.afterAuthenticate(
                AuthGrantCommand.builder().grantType("social")
                        .extras(Map.of(SocialBindPostAuthenticateHook.EXTRA_SOCIAL_BIND_TICKET, bindTicket)).build(),
                principal
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID.getCode());

        // 3. 跨租户票据匹配失败 (ticket=2002L vs principal=2001L) -> 113005 且消费销毁
        String otherTenantTicket = issueBindTicket(ticketStore, 2002L, "tenant_b");
        assertThatThrownBy(() -> hook.afterAuthenticate(
                AuthGrantCommand.builder().grantType("password")
                        .extras(Map.of(SocialBindPostAuthenticateHook.EXTRA_SOCIAL_BIND_TICKET, otherTenantTicket)).build(),
                principal
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID.getCode());
        assertThat(ticketStore.consumeBindTicket(otherTenantTicket)).isNull();

        // 4. 同租户合规绑定并透传 113006 抢绑异常
        when(bindingService.bind(any(BindSocialAccountCommand.class)))
                .thenThrow(new BusinessException(ExtAuthSocialResultCode.SOCIAL_ACCOUNT_ALREADY_BOUND));
        assertThatThrownBy(() -> hook.afterAuthenticate(
                AuthGrantCommand.builder().grantType("sms")
                        .extras(Map.of(SocialBindPostAuthenticateHook.EXTRA_SOCIAL_BIND_TICKET, bindTicket)).build(),
                principal
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_ACCOUNT_ALREADY_BOUND.getCode());
        verify(kernel, times(1)).clearLoginFailure(eq(2001L), eq("admin"), eq("social-bind:10"));

        // 5. 绑定成功分支
        Mockito.reset(bindingService);
        String freshTicket = issueBindTicket(ticketStore, 2001L, "tenant_a");
        hook.afterAuthenticate(
                AuthGrantCommand.builder().grantType("password")
                        .extras(Map.of(SocialBindPostAuthenticateHook.EXTRA_SOCIAL_BIND_TICKET, freshTicket)).build(),
                principal
        );
        verify(bindingService).bind(any(BindSocialAccountCommand.class));
        verify(kernel, times(2)).clearLoginFailure(eq(2001L), eq("admin"), eq("social-bind:10"));
    }

    private static SolidExtAuthSocialProperties enabledGithubProps() {
        SolidExtAuthSocialProperties props = new SolidExtAuthSocialProperties();
        props.setEnabled(true);
        props.setAllowedRedirectOrigins(List.of("http://localhost:28000", "http://localhost:28001"));
        SolidExtAuthSocialProperties.ProviderItem item = new SolidExtAuthSocialProperties.ProviderItem();
        item.setEnabled(true);
        item.setProvider("GITHUB");
        item.setDisplayName("GitHub");
        item.setClientId("gh-cid");
        item.setClientSecret("gh-secret");
        props.getProviders().put("github", item);
        return props;
    }

    private static String issueLoginTicket(InMemorySocialTicketStore store, Long tenantId, String tenantCode, Long userId) {
        return store.issueLoginTicket(
                SocialLoginTicketPayload.builder()
                        .tenantId(tenantId)
                        .tenantCode(tenantCode)
                        .userId(userId)
                        .providerKey("github")
                        .providerType("GITHUB")
                        .externalScope("")
                        .externalUserId("gh_123456")
                        .externalUsername("octocat")
                        .build(),
                Duration.ofSeconds(60)
        );
    }

    private static String issueBindTicket(InMemorySocialTicketStore store, Long tenantId, String tenantCode) {
        return store.issueBindTicket(
                SocialBindTicketPayload.builder()
                        .tenantId(tenantId)
                        .tenantCode(tenantCode)
                        .providerKey("github")
                        .providerType("GITHUB")
                        .externalScope("")
                        .externalUserId("gh_123456")
                        .externalUsername("octocat")
                        .build(),
                Duration.ofSeconds(600)
        );
    }
}
