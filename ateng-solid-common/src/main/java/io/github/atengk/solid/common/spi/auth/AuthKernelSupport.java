package io.github.atengk.solid.common.spi.auth;

import io.github.atengk.boot.core.exception.BusinessException;

/**
 * 认证内核公共能力支撑接口（SPI），向各授权策略与认证扩展模块安全暴露租户解析、图形验证码核验与作用域防爆破能力。
 *
 * @author Ateng
 * @since 2026-12-07
 */
public interface AuthKernelSupport {

    /**
     * 指示当前系统是否开启 SaaS 多租户模式。
     *
     * @return 开启多租户返回 {@code true}
     */
    boolean isMultiTenantEnabled();

    /**
     * 指示当前系统是否开启登录图形验证码防线。
     *
     * @return 开启图形验证码返回 {@code true}
     */
    boolean isCaptchaEnabled();

    /**
     * 解析并校验目标租户存在性、启停状态与授权有效期。
     * 优先匹配显式传入的 {@code tenantCode}，空白时兼容识别 {@code tenantIdHeader}，均为空时回落平台默认租户 {@code 000000}。
     *
     * @param tenantCode     请求参数中的目标租户业务编码（可空）
     * @param tenantIdHeader 请求头 {@code X-Tenant-Id} 中的工作租户标识（可空）
     * @return 解析且可用的轻量租户摘要
     * @throws BusinessException 租户不存在、已停用、已过期或格式非法时抛出 {@code 101005}
     */
    ResolvedAuthTenant resolveAvailableTenant(String tenantCode, String tenantIdHeader);

    /**
     * 当全局图形验证码开启时校验并原子消费一次一密图形验证码；未开启时静默放行。
     *
     * @param captchaKey  图形验证码流水键
     * @param captchaCode 用户填写的图形验证码内容
     * @throws BusinessException 验证码缺失、错误或已过期时抛出 {@code 101001}
     */
    void verifyCaptchaIfEnabled(String captchaKey, String captchaCode);

    /**
     * 前置检查客户端 IP 熔断与租户作用域主体是否处于防爆破锁定状态。
     *
     * @param tenantId   显式定界的租户主键
     * @param loginType  账号体系标识（如 {@code admin}）
     * @param accountKey 按授权通道隔离的主体锁定键（如用户名或 {@code otp:sms:138...}）
     * @param clientIp   客户端来源 IP（可空）
     * @throws LoginLockedException 任一维度处于锁定时直接抛出 {@code 101004}
     */
    void assertNotLocked(Long tenantId, String loginType, String accountKey, String clientIp);

    /**
     * 记录一次认证失败并判定是否触发防爆破锁定。
     * 若失败计数归零触发锁定，则直接抛出 {@link LoginLockedException}；未触发锁定时返回剩余可试次数供调用方按各自业务语义抛出对应错误码。
     *
     * @param tenantId   显式定界的租户主键
     * @param loginType  账号体系标识（如 {@code admin}）
     * @param accountKey 按授权通道隔离的主体锁定键
     * @param clientIp   客户端来源 IP（可空）
     * @return 未触发锁定时剩余可重试次数（保证 {@code >= 1}）
     * @throws LoginLockedException 达到失败上限触发 IP 熔断或账号锁定时抛出 {@code 101004}
     */
    int recordLoginFailureOrThrowLock(Long tenantId, String loginType, String accountKey, String clientIp);

    /**
     * 认证成功后清理指定租户作用域下的主体失败计数。
     *
     * @param tenantId   显式定界的租户主键
     * @param loginType  账号体系标识（如 {@code admin}）
     * @param accountKey 按授权通道隔离的主体锁定键
     */
    void clearLoginFailure(Long tenantId, String loginType, String accountKey);
}
