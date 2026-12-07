package io.github.atengk.solid.auth.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.defense.LoginFailureLockService;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.auth.properties.SolidAuthProperties;
import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.auth.LoginLockedException;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link DefaultAuthKernelSupport} 公共认证内核支撑实现单元测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class DefaultAuthKernelSupportTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<CaptchaTemplate> captchaProviderOf(CaptchaTemplate template) {
        ObjectProvider<CaptchaTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(template);
        return provider;
    }

    @Test
    @DisplayName("开关状态、可用租户解析与图形验证码核验应当严格按开关与入参裁决")
    void shouldResolveTenantAndVerifyCaptchaProperly() {
        SolidAuthProperties authProps = new SolidAuthProperties();
        authProps.setCaptchaEnabled(true);
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);

        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        when(tenantService.getTenantByCode("T2001")).thenReturn(TenantAuthDTO.builder()
                .tenantId(2001L)
                .tenantCode("T2001")
                .tenantName("二号租户")
                .status(CommonStatusEnum.NORMAL.getCode())
                .build());

        CaptchaTemplate captcha = mock(CaptchaTemplate.class);
        when(captcha.verify("k1", "1234")).thenReturn(true);
        when(captcha.verify("k1", "bad")).thenReturn(false);

        DefaultAuthKernelSupport support = new DefaultAuthKernelSupport(
                authProps,
                new TenantResolutionSupport(tenantProps, tenantService),
                captchaProviderOf(captcha),
                mock(LoginFailureLockService.class)
        );

        assertThat(support.isMultiTenantEnabled()).isTrue();
        assertThat(support.isCaptchaEnabled()).isTrue();

        ResolvedAuthTenant tenant = support.resolveAvailableTenant(" T2001 ", null);
        assertThat(tenant).isEqualTo(new ResolvedAuthTenant(2001L, "T2001", "二号租户"));

        support.verifyCaptchaIfEnabled(" k1 ", " 1234 ");
        verify(captcha).verify("k1", "1234");

        assertThatThrownBy(() -> support.verifyCaptchaIfEnabled("k1", "bad"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(AuthResultCode.CAPTCHA_INVALID.getCode());
    }

    @Test
    @DisplayName("防爆破检查、失败计数与清理应当正确区分支配锁维度与剩余次数")
    void shouldEnforceLockCheckRecordFailureAndClearAccountKey() {
        SolidAuthProperties authProps = new SolidAuthProperties();
        authProps.setCaptchaEnabled(false);
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(false);

        LoginFailureLockService lockService = mock(LoginFailureLockService.class);
        when(lockService.resolveClientIp("203.0.113.9")).thenReturn("203.0.113.9");
        when(lockService.isIpLocked("203.0.113.9")).thenReturn(false);
        when(lockService.isLocked("0", "admin", "otp:sms:13800138000")).thenReturn(false);
        when(lockService.recordFailure("0", "admin", "otp:sms:13800138000", "203.0.113.9"))
                .thenReturn(3)
                .thenReturn(0);
        when(lockService.getDisableTime("0", "admin", "otp:sms:13800138000")).thenReturn(300L);

        DefaultAuthKernelSupport support = new DefaultAuthKernelSupport(
                authProps,
                new TenantResolutionSupport(tenantProps, mock(RemoteTenantService.class)),
                captchaProviderOf(null),
                lockService
        );

        support.assertNotLocked(0L, "admin", "otp:sms:13800138000", "203.0.113.9");
        assertThat(support.recordLoginFailureOrThrowLock(0L, "admin", "otp:sms:13800138000", "203.0.113.9"))
                .isEqualTo(3);

        assertThatThrownBy(() -> support.recordLoginFailureOrThrowLock(
                0L, "admin", "otp:sms:13800138000", "203.0.113.9"
        ))
                .isInstanceOf(LoginLockedException.class)
                .satisfies(ex -> {
                    LoginLockedException locked = (LoginLockedException) ex;
                    assertThat(locked.getLockType()).isEqualTo(LoginLockedException.LOCK_TYPE_ACCOUNT);
                    assertThat(locked.getRemainSeconds()).isEqualTo(300L);
                });

        support.clearLoginFailure(0L, "admin", " otp:sms:13800138000 ");
        verify(lockService).clearFailure("0", "admin", "otp:sms:13800138000");

        support.clearLoginFailure(0L, "admin", "   ");
        verify(lockService, never()).clearFailure("0", "admin", "");

        verifyNoInteractions(mock(RemoteTenantService.class));
    }
}
