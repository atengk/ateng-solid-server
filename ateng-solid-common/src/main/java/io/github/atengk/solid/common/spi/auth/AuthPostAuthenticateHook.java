package io.github.atengk.solid.common.spi.auth;

/**
 * 认证后置协作钩子（SPI）：在主授权策略核验通过取得认证主体之后、正式签发管理端会话令牌之前按序执行。
 * 实现类可配合 Spring {@code @Order} 或 {@code Ordered} 接口声明执行顺序；
 * 任一钩子抛出运行时异常即原子阻断会话签发并落入登录失败审计，且不回滚主策略内已消耗的一次性凭据。
 *
 * @author Ateng
 * @since 2026-12-07
 */
public interface AuthPostAuthenticateHook {

    /**
     * 执行认证后置协作校验或状态关联动作（严禁篡改主体身份或另行签发会话）。
     *
     * @param command   本次认证授权输入指令
     * @param principal 已通过主授权策略核验的用户主体
     */
    void afterAuthenticate(AuthGrantCommand command, AuthenticatedPrincipal principal);
}
