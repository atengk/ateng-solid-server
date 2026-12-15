package io.github.atengk.solid.system.support;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.util.TransactionUtil;
import io.github.atengk.boot.satoken.cache.PermissionCacheService;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysPostMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysUserPostMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.core.Ordered;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

/**
 * {@link UserRelationSupport#evictAndLogoutAfterCommit} 提交后强退与 {@link AuthPostLogoutHook} 协作单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class UserRelationSupportPostLogoutHookTest {

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("evictAndLogoutAfterCommit 应当仅在事务提交回调触发时按 Ordered 执行登出钩子并隔离单钩子异常")
    void shouldInvokeOrderedHooksOnlyAfterCommitAndIsolateFailures() {
        List<String> events = new ArrayList<>();
        AuthPostLogoutHook failingFirstHook = new AuthPostLogoutHook() {
            @Override
            public void afterLogout(Long ownerTenantId, Long userId, String reason) {
                events.add("h1:" + ownerTenantId + ":" + userId + ":" + reason);
                throw new IllegalStateException("mock hook failure");
            }
        };
        AuthPostLogoutHook secondHook = orderedHook(Ordered.LOWEST_PRECEDENCE, (t, u, r) ->
                events.add("h2:" + t + ":" + u + ":" + r));
        AuthPostLogoutHook firstHook = orderedHook(Ordered.HIGHEST_PRECEDENCE, failingFirstHook);

        PermissionCacheService cacheService = mock(PermissionCacheService.class);
        UserRelationSupport support = new UserRelationSupport(
                mock(SysDeptMapper.class),
                mock(SysPostMapper.class),
                mock(SysRoleMapper.class),
                mock(SysUserPostMapper.class),
                mock(SysUserRoleMapper.class),
                cacheService,
                List.of(secondHook, firstHook)
        );

        AtomicReference<Runnable> afterCommitRef = new AtomicReference<>();
        try (MockedStatic<TransactionUtil> txMock = mockStatic(TransactionUtil.class);
             MockedStatic<LoginHelper> loginMock = mockStatic(LoginHelper.class)) {
            txMock.when(() -> TransactionUtil.executeAfterCommit(any(Runnable.class)))
                    .thenAnswer(inv -> {
                        afterCommitRef.set(inv.getArgument(0));
                        return null;
                    });
            loginMock.when(() -> LoginHelper.buildCompositeLoginId(anyString(), anyString()))
                    .thenAnswer(inv -> inv.getArgument(0) + ":" + inv.getArgument(1));

            support.evictAndLogoutAfterCommit(2001L, List.of(101L, 102L), true, true, AuthLogoutReasons.PASSWORD_RESET);
            assertThat(events).isEmpty();
            assertThat(afterCommitRef.get()).isNotNull();

            afterCommitRef.get().run();

            loginMock.verify(() -> LoginHelper.logoutByLoginType(SolidConstants.ADMIN_LOGIN_TYPE, "2001:101"));
            loginMock.verify(() -> LoginHelper.logoutByLoginType(SolidConstants.ADMIN_LOGIN_TYPE, "2001:102"));
            verify(cacheService).clearUserCache(SolidConstants.ADMIN_LOGIN_TYPE, "2001", "101");
            verify(cacheService).clearUserCache(SolidConstants.ADMIN_LOGIN_TYPE, "2001", "102");
        }

        assertThat(events).containsExactly(
                "h1:2001:101:PASSWORD_RESET",
                "h2:2001:101:PASSWORD_RESET",
                "h1:2001:102:PASSWORD_RESET",
                "h2:2001:102:PASSWORD_RESET"
        );
    }

    @Test
    @DisplayName("forceLogout 为 false 时不应触发登出钩子；四参重载应当默认回退 USER_DISABLED")
    void shouldSkipHooksWithoutForceLogoutAndDefaultReasonOnLegacyOverload() {
        List<String> events = new ArrayList<>();
        UserRelationSupport support = new UserRelationSupport(
                mock(SysDeptMapper.class),
                mock(SysPostMapper.class),
                mock(SysRoleMapper.class),
                mock(SysUserPostMapper.class),
                mock(SysUserRoleMapper.class),
                mock(PermissionCacheService.class),
                List.of((t, u, r) -> events.add(t + ":" + u + ":" + r))
        );

        try (MockedStatic<TransactionUtil> txMock = mockStatic(TransactionUtil.class);
             MockedStatic<LoginHelper> loginMock = mockStatic(LoginHelper.class)) {
            txMock.when(() -> TransactionUtil.executeAfterCommit(any(Runnable.class)))
                    .thenAnswer(inv -> {
                        inv.<Runnable>getArgument(0).run();
                        return null;
                    });
            loginMock.when(() -> LoginHelper.buildCompositeLoginId(anyString(), anyString()))
                    .thenAnswer(inv -> inv.getArgument(0) + ":" + inv.getArgument(1));

            support.evictAndLogoutAfterCommit(2001L, List.of(101L), true, false, AuthLogoutReasons.USER_DISABLED);
            assertThat(events).isEmpty();

            support.evictAndLogoutAfterCommit(2001L, List.of(101L), false, true);
            assertThat(events).containsExactly("2001:101:USER_DISABLED");
        }
    }

    private static AuthPostLogoutHook orderedHook(int order, AuthPostLogoutHook delegate) {
        return new OrderedHook(order, delegate);
    }

    private record OrderedHook(int order, AuthPostLogoutHook delegate) implements AuthPostLogoutHook, Ordered {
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
