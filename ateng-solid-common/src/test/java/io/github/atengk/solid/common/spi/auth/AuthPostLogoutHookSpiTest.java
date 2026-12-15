package io.github.atengk.solid.common.spi.auth;

import io.github.atengk.boot.core.enums.IBaseEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AuthPostLogoutHook} 与 {@link AuthLogoutReasons} 纯 Java SPI 契约与枚举隔离单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class AuthPostLogoutHookSpiTest {

    @Test
    @DisplayName("AuthLogoutReasons 应当暴露 6 个不重复标准原因常量、私有构造器且不实现 IBaseEnum")
    void shouldExposeSixDistinctReasonsWithoutIBaseEnum() throws Exception {
        List<String> reasons = List.of(
                AuthLogoutReasons.USER_LOGOUT,
                AuthLogoutReasons.ADMIN_KICKOUT,
                AuthLogoutReasons.USER_DISABLED,
                AuthLogoutReasons.USER_DELETED,
                AuthLogoutReasons.PASSWORD_RESET,
                AuthLogoutReasons.TENANT_UNAVAILABLE
        );
        assertThat(reasons).containsExactly(
                "USER_LOGOUT",
                "ADMIN_KICKOUT",
                "USER_DISABLED",
                "USER_DELETED",
                "PASSWORD_RESET",
                "TENANT_UNAVAILABLE"
        ).doesNotHaveDuplicates();

        assertThat(IBaseEnum.class.isAssignableFrom(AuthLogoutReasons.class)).isFalse();
        assertThat(IBaseEnum.class.isAssignableFrom(AuthPostLogoutHook.class)).isFalse();
        assertThat(AuthPostLogoutHook.class.isAnnotationPresent(FunctionalInterface.class)).isTrue();

        Constructor<AuthLogoutReasons> ctor = AuthLogoutReasons.class.getDeclaredConstructor();
        assertThat(Modifier.isPrivate(ctor.getModifiers())).isTrue();
    }

    @Test
    @DisplayName("AuthPostLogoutHook 应当支持函数式调用并透传归属租户、用户主键与登出原因")
    void shouldInvokeFunctionalHookWithExpectedIdentityAndReason() {
        AtomicReference<String> captured = new AtomicReference<>();
        AuthPostLogoutHook hook = (ownerTenantId, userId, reason) ->
                captured.set(ownerTenantId + ":" + userId + ":" + reason);

        hook.afterLogout(2001L, 101L, AuthLogoutReasons.USER_LOGOUT);
        assertThat(captured.get()).isEqualTo("2001:101:USER_LOGOUT");
    }
}
