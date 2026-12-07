package io.github.atengk.solid.ext.auth.otp.grant;

import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;

/**
 * 电子邮箱验证码授权策略处理器（{@code grantType = "email"}）。
 *
 * @author Ateng
 * @since 2026-12-07
 */
public class EmailOtpAuthGrantHandler extends AbstractOtpAuthGrantHandler {

    /**
     * 构造电子邮箱验证码授权处理器。
     *
     * @param authKernelSupport       认证内核通用支撑 SPI
     * @param otpCodeStore            三维验证码存储
     * @param remoteUserService       用户远程定界查询契约
     * @param remotePermissionService 角色权限远程契约
     */
    public EmailOtpAuthGrantHandler(
            AuthKernelSupport authKernelSupport,
            OtpCodeStore otpCodeStore,
            RemoteUserService remoteUserService,
            RemotePermissionService remotePermissionService
    ) {
        super(OtpChannel.EMAIL, authKernelSupport, otpCodeStore, remoteUserService, remotePermissionService);
    }
}
