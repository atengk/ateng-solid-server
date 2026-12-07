package io.github.atengk.solid.common.spi.auth;

import io.github.atengk.solid.common.constant.SolidConstants;

/**
 * 认证授权策略扩展点（SPI），按登录体系 {@code loginType} 与授权模式 {@code grantType} 解耦主流程与具体凭据校验算法。
 *
 * @author Ateng
 * @since 2026-11-25
 */
public interface AuthGrantHandler {

    /**
     * 返回当前策略处理器归属的登录账号体系标识（默认管理端 {@code "admin"}，向后兼容既有单体系处理器）。
     *
     * @return 非空登录体系标识
     */
    default String getLoginType() {
        return SolidConstants.ADMIN_LOGIN_TYPE;
    }

    /**
     * 返回当前策略处理器支持的授权模式标识（例如 {@code "password"}）。
     *
     * @return 非空授权模式标识
     */
    String getGrantType();

    /**
     * 执行特定授权模式下的身份核验并返回通过认证的主体身份信息。
     *
     * @param command 认证凭据与请求上下文指令，不可为 {@code null}
     * @return 认证通过的主体身份信息
     */
    AuthenticatedPrincipal authenticate(AuthGrantCommand command);

    /**
     * 解析登录失败审计日志展示的脱敏主体账号标识（默认回退 {@link AuthGrantCommand#getUsername()}）。
     * 无用户名授权模式（如验证码、社交登录）应覆盖返回带通道前缀的脱敏标识，避免审计记录出现空串或隐私明文。
     *
     * @param command 本次认证输入指令
     * @return 用于登录失败审计日志记录的安全展示账号
     */
    default String resolveAuditUsername(AuthGrantCommand command) {
        return command != null && command.getUsername() != null ? command.getUsername().trim() : "";
    }

    /**
     * 解析登录成功审计日志写入的描述消息（默认 {@code "登录成功"}）。
     * 扩展授权策略可返回渠道专属文案（如 {@code "短信验证码登录成功"}）以便审计检索区分。
     *
     * @return 非空登录成功审计描述文案
     */
    default String resolveLoginSuccessMessage() {
        return "登录成功";
    }
}
