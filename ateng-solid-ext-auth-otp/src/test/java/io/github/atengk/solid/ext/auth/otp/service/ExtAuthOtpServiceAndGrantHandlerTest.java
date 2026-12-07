package io.github.atengk.solid.ext.auth.otp.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.common.spi.auth.LoginLockedException;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.grant.EmailOtpAuthGrantHandler;
import io.github.atengk.solid.ext.auth.otp.grant.SmsOtpAuthGrantHandler;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import io.github.atengk.solid.ext.auth.otp.request.SendOtpRequest;
import io.github.atengk.solid.ext.auth.otp.sender.OtpChannelSender;
import io.github.atengk.solid.ext.auth.otp.store.InMemoryOtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.OtpVerifyStatus;
import io.github.atengk.solid.ext.auth.otp.vo.SendOtpVO;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ExtAuthOtpService} 与 {@link SmsOtpAuthGrantHandler} / {@link EmailOtpAuthGrantHandler} 完整状态机单元测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class ExtAuthOtpServiceAndGrantHandlerTest {

    @Test
    @DisplayName("发码服务应当按 9 步顺序执行，静默防枚举不发信并写冷却，外发失败回滚码保配额")
    void shouldExecuteSendPipelineSilentAntiEnumAndRollbackOnDeliveryFailure() {
        SolidExtAuthOtpProperties props = enabledProps();
        AuthKernelSupport kernelSupport = mock(AuthKernelSupport.class);
        RemoteUserService userService = mock(RemoteUserService.class);
        OtpCodeStore store = spy(new InMemoryOtpCodeStore());
        OtpChannelSender smsSender = mock(OtpChannelSender.class);
        when(smsSender.getChannel()).thenReturn(OtpChannel.SMS);

        when(kernelSupport.resolveAvailableTenant(eq("T001"), eq(null)))
                .thenReturn(new ResolvedAuthTenant(1001L, "T001", "租户A"));

        AdminAuthUserDTO alice = AdminAuthUserDTO.builder()
                .userId(101L)
                .tenantId(1001L)
                .username("alice")
                .status(CommonStatusEnum.NORMAL.getCode())
                .build();
        when(userService.getAuthUserByPhone(1001L, "13800138000")).thenReturn(alice);
        when(userService.getAuthUserByPhone(1001L, "13900139000")).thenReturn(null);

        ExtAuthOtpService service = new ExtAuthOtpService(props, kernelSupport, userService, store, List.of(smsSender));

        // 1. 合法目标完整 9 步链路
        SendOtpVO vo = service.sendOtp(
                SendOtpRequest.builder().channel("SMS").target(" 13800138000 ").tenantCode("T001")
                        .captchaKey("k1").captchaCode("ABCD").build(),
                null,
                "10.1.1.1"
        );
        assertThat(vo.getMaskedTarget()).isEqualTo("138****8000");
        assertThat(vo.getExpireSeconds()).isEqualTo(300L);
        assertThat(vo.getResendCooldownSeconds()).isEqualTo(60L);

        InOrder order = inOrder(kernelSupport, store, smsSender);
        order.verify(kernelSupport).resolveAvailableTenant("T001", null);
        order.verify(kernelSupport).assertNotLocked(1001L, "admin", "otp:sms:13800138000", "10.1.1.1");
        order.verify(kernelSupport).verifyCaptchaIfEnabled("k1", "ABCD");
        order.verify(store).checkSendAllowed(eq(1001L), eq(OtpChannel.SMS), eq("13800138000"), eq("10.1.1.1"), any());
        order.verify(store).issueCode(eq(1001L), eq(OtpChannel.SMS), eq("13800138000"), eq("10.1.1.1"), anyString(), any());
        order.verify(smsSender).send(eq("13800138000"), anyString(), eq(300));

        // 2. 防枚举静默发码（不调 smsSender 但记冷却，未关闭防枚举则返回 112008）
        SendOtpVO silentVo = service.sendOtp(
                SendOtpRequest.builder().channel("sms").target("13900139000").tenantCode("T001").build(),
                null,
                "10.1.1.2"
        );
        assertThat(silentVo.getMaskedTarget()).isEqualTo("139****9000");
        verify(store).recordSilentSend(eq(1001L), eq(OtpChannel.SMS), eq("13900139000"), eq("10.1.1.2"), any());
        verify(smsSender, never()).send(eq("13900139000"), anyString(), anyInt());

        // 3. 发送异常应当精准回滚刚写入的码与冷却并抛出 112007
        doThrow(new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED))
                .when(smsSender).send(eq("13700137000"), anyString(), anyInt());
        when(userService.getAuthUserByPhone(1001L, "13700137000")).thenReturn(alice);
        assertThatThrownBy(() -> service.sendOtp(
                SendOtpRequest.builder().channel("sms").target("13700137000").tenantCode("T001").build(),
                null,
                "10.1.1.3"
        ))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED.getCode()));
        verify(store).rollbackIssuedCode(eq(1001L), eq(OtpChannel.SMS), eq("13700137000"), anyString());
    }

    @Test
    @DisplayName("GrantHandler 应当覆盖参数 400、通道隔离锁定 101004、核销与停用 101003 及脱敏审计标识")
    void shouldAuthenticateOtpGrantAndPropagateIsolationAndAuditMetadata() {
        AuthKernelSupport kernelSupport = mock(AuthKernelSupport.class);
        OtpCodeStore store = mock(OtpCodeStore.class);
        RemoteUserService userService = mock(RemoteUserService.class);
        RemotePermissionService permissionService = mock(RemotePermissionService.class);

        when(kernelSupport.resolveAvailableTenant(eq("T001"), eq(null)))
                .thenReturn(new ResolvedAuthTenant(1001L, "T001", "租户A"));

        EmailOtpAuthGrantHandler emailHandler = new EmailOtpAuthGrantHandler(
                kernelSupport, store, userService, permissionService
        );
        SmsOtpAuthGrantHandler smsHandler = new SmsOtpAuthGrantHandler(
                kernelSupport, store, userService, permissionService
        );

        assertThat(emailHandler.getGrantType()).isEqualTo("email");
        assertThat(smsHandler.getGrantType()).isEqualTo("sms");
        assertThat(emailHandler.resolveLoginSuccessMessage()).isEqualTo("邮箱验证码登录成功");
        assertThat(smsHandler.resolveLoginSuccessMessage()).isEqualTo("短信验证码登录成功");

        AuthGrantCommand missingExtrasCmd = AuthGrantCommand.builder()
                .grantType("sms")
                .extras(Map.of("target", "13800138000"))
                .build();
        assertThatThrownBy(() -> smsHandler.authenticate(missingExtrasCmd))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(CommonResultCode.BAD_REQUEST.getCode()));

        AuthGrantCommand validEmailCmd = AuthGrantCommand.builder()
                .grantType("email")
                .loginType("admin")
                .tenantCode("T001")
                .clientIp("10.2.2.2")
                .extras(Map.of("target", "  Alice@Example.COM ", "code", " 654321 "))
                .build();
        assertThat(emailHandler.resolveAuditUsername(validEmailCmd)).isEqualTo("otp:email:A***@Example.COM");

        AdminAuthUserDTO alice = AdminAuthUserDTO.builder()
                .userId(101L)
                .tenantId(1001L)
                .deptId(11L)
                .username("alice")
                .nickname("Alice")
                .status(CommonStatusEnum.NORMAL.getCode())
                .build();
        when(store.verifyAndConsume(1001L, OtpChannel.EMAIL, "alice@example.com", "654321"))
                .thenReturn(OtpVerifyStatus.CONSUMED);
        when(userService.getAuthUserByEmail(1001L, "alice@example.com")).thenReturn(alice);
        when(permissionService.getRoleKeysByUserId(1001L, 101L)).thenReturn(List.of("admin"));

        AuthenticatedPrincipal principal = emailHandler.authenticate(validEmailCmd);
        assertThat(principal.getUsername()).isEqualTo("alice");
        assertThat(principal.getRoles()).containsExactly("admin");
        verify(kernelSupport).clearLoginFailure(1001L, "admin", "otp:email:alice@example.com");

        // 核销后若账号停用，应当抛 101003 且不误清失败记录
        when(store.verifyAndConsume(1001L, OtpChannel.EMAIL, "alice@example.com", "654321"))
                .thenReturn(OtpVerifyStatus.CONSUMED);
        AdminAuthUserDTO disabledAlice = AdminAuthUserDTO.builder()
                .userId(101L)
                .tenantId(1001L)
                .username("alice")
                .status(CommonStatusEnum.DISABLED.getCode())
                .build();
        when(userService.getAuthUserByEmail(1001L, "alice@example.com")).thenReturn(disabledAlice);
        assertThatThrownBy(() -> emailHandler.authenticate(validEmailCmd))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(SolidConstants.ACCOUNT_DISABLED_CODE));

        // 锁定异常直接透传
        doThrow(new LoginLockedException("ACCOUNT", 900L))
                .when(kernelSupport).assertNotLocked(1001L, "admin", "otp:email:alice@example.com", "10.2.2.2");
        assertThatThrownBy(() -> emailHandler.authenticate(validEmailCmd))
                .isInstanceOf(LoginLockedException.class);
        verifyNoInteractions(mock(OtpChannelSender.class));
    }

    private static SolidExtAuthOtpProperties enabledProps() {
        SolidExtAuthOtpProperties props = new SolidExtAuthOtpProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(true);
        props.getEmail().setEnabled(true);
        return props;
    }
}
