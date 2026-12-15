package io.github.atengk.solid.common.spi.auth;

/**
 * {@link AuthPostLogoutHook} 标准触发原因常量集合（不实现 {@code IBaseEnum}，避免污染纯内核静态枚举端点）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class AuthLogoutReasons {

    /**
     * 用户主动注销退出当前会话
     */
    public static final String USER_LOGOUT = "USER_LOGOUT";

    /**
     * 管理员在在线会话治理中强制踢出目标会话
     */
    public static final String ADMIN_KICKOUT = "ADMIN_KICKOUT";

    /**
     * 用户账号被停用
     */
    public static final String USER_DISABLED = "USER_DISABLED";

    /**
     * 用户账号被删除
     */
    public static final String USER_DELETED = "USER_DELETED";

    /**
     * 用户密码被管理员重置
     */
    public static final String PASSWORD_RESET = "PASSWORD_RESET";

    /**
     * 所属租户被停用、删除或授权到期导致全租户强退
     */
    public static final String TENANT_UNAVAILABLE = "TENANT_UNAVAILABLE";

    private AuthLogoutReasons() {
    }
}
