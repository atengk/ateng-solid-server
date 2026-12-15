package io.github.atengk.solid.common.spi.auth;

/**
 * 登出与强制踢出后置协作钩子（SPI），在主会话主动注销、在线强退或用户/租户状态变更强退时按序执行。
 * 任一钩子抛出的异常均由调用方捕获并记录 WARN 日志，严禁阻断主会话注销流程。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@FunctionalInterface
public interface AuthPostLogoutHook {

    /**
     * 执行主会话注销或强退后的扩展级联清理动作（例如吊销关联 OAuth2/OIDC 令牌家族）。
     *
     * @param ownerTenantId 目标用户归属租户主键（不可为 {@code null}；无法解析时调用方跳过）
     * @param userId        目标用户主键（为 {@code null} 时表示整租户级强退，由实现方按需处理或忽略）
     * @param reason        触发原因编码，取值对齐 {@link AuthLogoutReasons}
     */
    void afterLogout(Long ownerTenantId, Long userId, String reason);
}
