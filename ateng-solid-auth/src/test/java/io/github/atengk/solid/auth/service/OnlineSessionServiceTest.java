package io.github.atengk.solid.auth.service;

import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.satoken.model.OnlineUser;
import io.github.atengk.boot.satoken.model.OnlineUserQuery;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.auth.request.OnlineSessionQuery;
import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.auth.security.OpaqueSessionHandleCodec;
import io.github.atengk.solid.auth.vo.OnlineSessionVO;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.core.Ordered;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/**
 * {@link OnlineSessionService} 时区锁定（{@code Asia/Shanghai}）与越界分页边界防御 Layer 1 单元测试。
 *
 * @author Ateng
 * @since 2026-11-27
 */
class OnlineSessionServiceTest {

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("在线会话 loginTime 应当固定按 Asia/Shanghai 转换，不受 JVM 默认时区漂移影响")
    void shouldFormatLoginTimeUsingFixedAsiaShanghaiZone() {
        TimeZone previousTz = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        try {
            OpaqueSessionHandleCodec codec = mock(OpaqueSessionHandleCodec.class);
            when(codec.encode(SolidConstants.ADMIN_LOGIN_TYPE, "0", "tok-1")).thenReturn("opaque-1");
            when(codec.maskToken("tok-1")).thenReturn("tok-****1");

            long loginMillis = Instant.parse("2026-11-27T01:30:00Z").toEpochMilli();
            OnlineUser rawUser = OnlineUser.builder()
                    .tokenValue("tok-1")
                    .userId("1001")
                    .userAccount("alice")
                    .userName("爱丽丝")
                    .tenantId("0")
                    .loginDevice("PC")
                    .loginIp("127.0.0.1")
                    .loginTime(loginMillis)
                    .tokenTimeout(86400L)
                    .build();

            OnlineSessionService service = new OnlineSessionService(codec);
            TenantContextHolder.setTenantId("0");
            try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
                helper.when(LoginHelper::getOnlineSessionMaxScanLimit).thenReturn(2000);
                helper.when(() -> LoginHelper.searchOnlineUserPage(
                        eq(SolidConstants.ADMIN_LOGIN_TYPE),
                        any(OnlineUserQuery.class),
                        eq(1),
                        eq(10)
                )).thenReturn(PageResult.of(List.of(rawUser), 1L, 1L, 10L, 1L));
                helper.when(() -> LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("tok-1");

                PageResult<OnlineSessionVO> page = service.page(new OnlineSessionQuery());

                ArgumentCaptor<OnlineUserQuery> queryCaptor = ArgumentCaptor.forClass(OnlineUserQuery.class);
                helper.verify(() -> LoginHelper.searchOnlineUserPage(
                        eq(SolidConstants.ADMIN_LOGIN_TYPE),
                        queryCaptor.capture(),
                        eq(1),
                        eq(10)
                ));
                OnlineUserQuery capturedQuery = queryCaptor.getValue();
                assertThat(capturedQuery.getTenantId()).isEqualTo("0");
                assertThat(capturedQuery.getPrioritizeTokenValue()).isEqualTo("tok-1");

                assertThat(page.getRecords()).hasSize(1);
                assertThat(page.getRecords().getFirst().getLoginTime())
                        .isEqualTo(LocalDateTime.of(2026, 11, 27, 9, 30, 0));
                assertThat(ZoneId.systemDefault().getId()).isEqualTo("UTC");
            }
        } finally {
            TimeZone.setDefault(previousTz);
        }
    }

    @Test
    @DisplayName("超出 Integer.MAX_VALUE 或最大扫描上限的页码应当直接返回空分页，绝不穿透到底层 int 强转")
    void shouldReturnEmptyPageWhenCurrentOverflowsOrExceedsScanLimit() {
        OpaqueSessionHandleCodec codec = mock(OpaqueSessionHandleCodec.class);
        OnlineSessionService service = new OnlineSessionService(codec);
        TenantContextHolder.setTenantId("0");

        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(LoginHelper::getOnlineSessionMaxScanLimit).thenReturn(2000);

            OnlineSessionQuery overflowQuery = new OnlineSessionQuery();
            overflowQuery.setCurrent((long) Integer.MAX_VALUE + 5L);
            overflowQuery.setSize(100L);
            PageResult<OnlineSessionVO> overflowRes = service.page(overflowQuery);
            assertThat(overflowRes.getRecords()).isEmpty();
            assertThat(overflowRes.getCurrent()).isEqualTo((long) Integer.MAX_VALUE + 5L);

            OnlineSessionQuery beyondScanQuery = new OnlineSessionQuery();
            beyondScanQuery.setCurrent(21L);
            beyondScanQuery.setSize(100L);
            PageResult<OnlineSessionVO> beyondRes = service.page(beyondScanQuery);
            assertThat(beyondRes.getRecords()).isEmpty();
            assertThat(beyondRes.getCurrent()).isEqualTo(21L);

            helper.verify(() -> LoginHelper.searchOnlineUserPage(
                    any(), any(OnlineUserQuery.class), anyInt(), anyInt()), never());
        }
    }

    @Test
    @DisplayName("kickout 应当在踢出前反查目标真实身份并触发 Ordered 登出钩子，隔离钩子异常且不误传操作人身份")
    void shouldLookupTargetIdentityBeforeKickoutAndIsolateHookFailures() {
        OpaqueSessionHandleCodec codec = mock(OpaqueSessionHandleCodec.class);
        when(codec.decode(SolidConstants.ADMIN_LOGIN_TYPE, "2001", "handle-target")).thenReturn("target-tok");

        List<String> events = new ArrayList<>();
        AuthPostLogoutHook failingFirst = new OrderedLogoutHook(Ordered.HIGHEST_PRECEDENCE, (t, u, r) -> {
            events.add("h1:" + t + ":" + u + ":" + r);
            throw new IllegalStateException("mock kickout hook failure");
        });
        AuthPostLogoutHook second = new OrderedLogoutHook(Ordered.LOWEST_PRECEDENCE, (t, u, r) ->
                events.add("h2:" + t + ":" + u + ":" + r));

        OnlineSessionService service = new OnlineSessionService(codec, List.of(second, failingFirst));
        TenantContextHolder.setTenantId("2001");

        OnlineUser targetUser = OnlineUser.builder()
                .tokenValue("target-tok")
                .tenantId("2001")
                .userId("9009")
                .build();

        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(() -> LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("operator-tok");
            helper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(1L);
            helper.when(() -> LoginHelper.getOnlineUserByToken(SolidConstants.ADMIN_LOGIN_TYPE, "target-tok"))
                    .thenReturn(targetUser);
            helper.when(() -> LoginHelper.kickoutByTokenForTenant(
                    SolidConstants.ADMIN_LOGIN_TYPE, "target-tok", "2001")).thenReturn(true);

            service.kickout("handle-target");

            InOrder order = Mockito.inOrder(LoginHelper.class);
            order.verify(helper, () -> LoginHelper.getOnlineUserByToken(
                    SolidConstants.ADMIN_LOGIN_TYPE, "target-tok"));
            order.verify(helper, () -> LoginHelper.kickoutByTokenForTenant(
                    SolidConstants.ADMIN_LOGIN_TYPE, "target-tok", "2001"));
        }

        assertThat(events).containsExactly(
                "h1:2001:9009:" + AuthLogoutReasons.ADMIN_KICKOUT,
                "h2:2001:9009:" + AuthLogoutReasons.ADMIN_KICKOUT
        );
    }

    @Test
    @DisplayName("目标会话已自然过期时 kickout 不应触发登出后置钩子")
    void shouldSkipPostLogoutHooksWhenTargetSessionAlreadyExpired() {
        OpaqueSessionHandleCodec codec = mock(OpaqueSessionHandleCodec.class);
        when(codec.decode(SolidConstants.ADMIN_LOGIN_TYPE, "2001", "handle-expired")).thenReturn("expired-tok");

        List<String> events = new ArrayList<>();
        OnlineSessionService service = new OnlineSessionService(
                codec, List.of((t, u, r) -> events.add(t + ":" + u + ":" + r)));
        TenantContextHolder.setTenantId("2001");

        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(() -> LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("operator-tok");
            helper.when(() -> LoginHelper.getOnlineUserByToken(SolidConstants.ADMIN_LOGIN_TYPE, "expired-tok"))
                    .thenReturn(OnlineUser.builder().tokenValue("expired-tok").tenantId("2001").userId("9009").build());
            helper.when(() -> LoginHelper.kickoutByTokenForTenant(
                    SolidConstants.ADMIN_LOGIN_TYPE, "expired-tok", "2001")).thenReturn(false);

            service.kickout("handle-expired");
        }

        assertThat(events).isEmpty();
    }

    @Test
    @DisplayName("在线会话分页应当透传归一化 loginDevice 与精确 deviceId 并回显 deviceId，非法设备类型抛出 400")
    void shouldFilterByLoginDeviceAndDeviceIdAndRejectInvalidDevice() {
        OpaqueSessionHandleCodec codec = mock(OpaqueSessionHandleCodec.class);
        when(codec.encode(SolidConstants.ADMIN_LOGIN_TYPE, "0", "desk-tok")).thenReturn("opaque-desk");
        when(codec.maskToken("desk-tok")).thenReturn("desk****tok");

        OnlineUser deskUser = OnlineUser.builder()
                .tokenValue("desk-tok")
                .userId("1001")
                .userAccount("alice")
                .userName("爱丽丝")
                .tenantId("0")
                .loginDevice(SolidConstants.CLIENT_DEVICE_DESKTOP)
                .deviceId("desk-win-0001")
                .loginIp("127.0.0.1")
                .tokenTimeout(604800L)
                .build();

        OnlineSessionService service = new OnlineSessionService(codec);
        TenantContextHolder.setTenantId("0");

        OnlineSessionQuery invalidQuery = new OnlineSessionQuery();
        invalidQuery.setLoginDevice("MOBILE");
        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(LoginHelper::getOnlineSessionMaxScanLimit).thenReturn(2000);
            assertThatThrownBy(() -> service.page(invalidQuery))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.BAD_REQUEST.getCode());
        }

        OnlineSessionQuery validQuery = new OnlineSessionQuery();
        validQuery.setLoginDevice(" desktop ");
        validQuery.setDeviceId(" desk-win-0001 ");
        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(LoginHelper::getOnlineSessionMaxScanLimit).thenReturn(2000);
            helper.when(() -> LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("other-tok");
            helper.when(() -> LoginHelper.searchOnlineUserPage(
                    eq(SolidConstants.ADMIN_LOGIN_TYPE),
                    any(OnlineUserQuery.class),
                    eq(1),
                    eq(10)
            )).thenReturn(PageResult.of(List.of(deskUser), 1L, 1L, 10L, 1L));

            PageResult<OnlineSessionVO> res = service.page(validQuery);

            ArgumentCaptor<OnlineUserQuery> queryCaptor = ArgumentCaptor.forClass(OnlineUserQuery.class);
            helper.verify(() -> LoginHelper.searchOnlineUserPage(
                    eq(SolidConstants.ADMIN_LOGIN_TYPE),
                    queryCaptor.capture(),
                    eq(1),
                    eq(10)
            ));
            assertThat(queryCaptor.getValue().getLoginDevice()).isEqualTo(SolidConstants.CLIENT_DEVICE_DESKTOP);
            assertThat(queryCaptor.getValue().getDeviceId()).isEqualTo("desk-win-0001");
            assertThat(res.getRecords()).hasSize(1);
            assertThat(res.getRecords().getFirst().getDeviceId()).isEqualTo("desk-win-0001");
        }
    }

    @Test
    @DisplayName("后台单会话强退存在其他活跃会话时不应触发 AuthPostLogoutHook，个人会话自管须锁定归属租户并防越权/防自踢")
    void shouldGuardKickoutLastSessionAndEnforcePersonalSessionOwnership() {
        OpaqueSessionHandleCodec codec = mock(OpaqueSessionHandleCodec.class);
        when(codec.decode(SolidConstants.ADMIN_LOGIN_TYPE, "2001", "handle-other")).thenReturn("other-tok");
        when(codec.decode(SolidConstants.ADMIN_LOGIN_TYPE, "0", "handle-self")).thenReturn("self-tok");
        when(codec.decode(SolidConstants.ADMIN_LOGIN_TYPE, "0", "handle-stranger")).thenReturn("stranger-tok");
        when(codec.decode(SolidConstants.ADMIN_LOGIN_TYPE, "0", "handle-my-desk")).thenReturn("my-desk-tok");
        when(codec.encode(SolidConstants.ADMIN_LOGIN_TYPE, "0", "self-tok")).thenReturn("handle-self");
        when(codec.maskToken("self-tok")).thenReturn("self****tok");

        List<String> hookEvents = new ArrayList<>();
        OnlineSessionService service = new OnlineSessionService(
                codec, List.of((t, u, r) -> hookEvents.add(t + ":" + u + ":" + r))
        );

        // 1. 后台 kickout 后仍有剩余活跃会话，不触发 AuthPostLogoutHook
        TenantContextHolder.setTenantId("2001");
        StpLogic stpLogic = mock(StpLogic.class);
        when(stpLogic.getTokenValueListByLoginId("2001:9009")).thenReturn(List.of("another-active-tok"));
        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(() -> LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("operator-tok");
            helper.when(() -> LoginHelper.getOnlineUserByToken(SolidConstants.ADMIN_LOGIN_TYPE, "other-tok"))
                    .thenReturn(OnlineUser.builder().tokenValue("other-tok").tenantId("2001").userId("9009").build());
            helper.when(() -> LoginHelper.kickoutByTokenForTenant(
                    SolidConstants.ADMIN_LOGIN_TYPE, "other-tok", "2001")).thenReturn(true);
            helper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(stpLogic);
            helper.when(() -> LoginHelper.buildCompositeLoginId("2001", "9009")).thenReturn("2001:9009");

            service.kickout("handle-other");
        }
        assertThat(hookEvents).isEmpty();

        // 2. 个人在线会话列表即便在跨租户观察态下也强锁定 ownerTenantId=0 与 userId=1
        TenantContextHolder.setTenantId("9999");
        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("0");
            helper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(1L);
            helper.when(() -> LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("self-tok");
            OnlineUser selfSession = OnlineUser.builder()
                    .tokenValue("self-tok")
                    .tenantId("0")
                    .userId("1")
                    .userAccount("superadmin")
                    .loginDevice(SolidConstants.CLIENT_DEVICE_WEB)
                    .tokenTimeout(86400L)
                    .build();
            helper.when(() -> LoginHelper.searchOnlineUserPage(
                    eq(SolidConstants.ADMIN_LOGIN_TYPE),
                    any(OnlineUserQuery.class),
                    eq(1),
                    eq(100)
            )).thenReturn(PageResult.of(List.of(selfSession), 1L, 1L, 100L, 1L));

            List<OnlineSessionVO> personalSessions = service.listCurrentUserSessions();
            assertThat(personalSessions).hasSize(1);
            assertThat(personalSessions.getFirst().isCurrentSession()).isTrue();

            ArgumentCaptor<OnlineUserQuery> personalQueryCaptor = ArgumentCaptor.forClass(OnlineUserQuery.class);
            helper.verify(() -> LoginHelper.searchOnlineUserPage(
                    eq(SolidConstants.ADMIN_LOGIN_TYPE),
                    personalQueryCaptor.capture(),
                    eq(1),
                    eq(100)
            ));
            assertThat(personalQueryCaptor.getValue().getTenantId()).isEqualTo("0");
            assertThat(personalQueryCaptor.getValue().getUserId()).isEqualTo("1");

            // 3. 个人自踢禁止踢当前会话 (101007)
            assertThatThrownBy(() -> service.kickoutCurrentUserSession("handle-self"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(AuthResultCode.CANNOT_KICKOUT_SELF.getCode());

            // 4. 个人自踢禁止越权踢他人会话 (403)
            helper.when(() -> LoginHelper.getOnlineUserByToken(SolidConstants.ADMIN_LOGIN_TYPE, "stranger-tok"))
                    .thenReturn(OnlineUser.builder().tokenValue("stranger-tok").tenantId("0").userId("2").build());
            assertThatThrownBy(() -> service.kickoutCurrentUserSession("handle-stranger"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(CommonResultCode.FORBIDDEN.getCode());

            // 5. 踢出本人另一台设备：仍有当前会话活跃时不触发 AuthPostLogoutHook
            helper.when(() -> LoginHelper.getOnlineUserByToken(SolidConstants.ADMIN_LOGIN_TYPE, "my-desk-tok"))
                    .thenReturn(OnlineUser.builder().tokenValue("my-desk-tok").tenantId("0").userId("1").build());
            helper.when(() -> LoginHelper.kickoutByTokenForTenant(
                    SolidConstants.ADMIN_LOGIN_TYPE, "my-desk-tok", "0")).thenReturn(true);
            when(stpLogic.getTokenValueListByLoginId("0:1")).thenReturn(List.of("self-tok"));
            helper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(stpLogic);
            helper.when(() -> LoginHelper.buildCompositeLoginId("0", "1")).thenReturn("0:1");

            service.kickoutCurrentUserSession("handle-my-desk");
            assertThat(hookEvents).isEmpty();
        }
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
}
