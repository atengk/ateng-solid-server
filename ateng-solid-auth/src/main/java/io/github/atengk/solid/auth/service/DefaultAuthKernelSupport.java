package io.github.atengk.solid.auth.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.defense.LoginFailureLockService;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.auth.properties.SolidAuthProperties;
import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.LoginLockedException;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * {@link AuthKernelSupport} 默认内核实现，向认证策略与可插拔认证扩展统一提供租户解析、图形验证码消费与 IP/作用域防爆破防线。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Component
@RequiredArgsConstructor
public class DefaultAuthKernelSupport implements AuthKernelSupport {

    private final SolidAuthProperties authProperties;
    private final TenantResolutionSupport tenantResolutionSupport;
    private final ObjectProvider<CaptchaTemplate> captchaTemplateProvider;
    private final LoginFailureLockService loginFailureLockService;

    @Override
    public boolean isMultiTenantEnabled() {
        return tenantResolutionSupport.isMultiTenantEnabled();
    }

    @Override
    public boolean isCaptchaEnabled() {
        return authProperties != null && authProperties.isCaptchaEnabled();
    }

    @Override
    public ResolvedAuthTenant resolveAvailableTenant(String tenantCode, String tenantIdHeader) {
        TenantAuthDTO tenant = tenantResolutionSupport.resolveAvailableTenant(tenantCode, tenantIdHeader);
        return new ResolvedAuthTenant(tenant.getTenantId(), tenant.getTenantCode(), tenant.getTenantName());
    }

    @Override
    public void verifyCaptchaIfEnabled(String captchaKey, String captchaCode) {
        if (!isCaptchaEnabled()) {
            return;
        }
        CaptchaTemplate captchaTemplate = captchaTemplateProvider.getIfAvailable();
        if (captchaTemplate == null) {
            throw new IllegalStateException("已启用登录图形验证码，但容器未装配 CaptchaTemplate");
        }
        if (!StringUtils.hasText(captchaKey) || !StringUtils.hasText(captchaCode)) {
            throw new BusinessException(AuthResultCode.CAPTCHA_INVALID);
        }
        boolean matched = captchaTemplate.verify(captchaKey.trim(), captchaCode.trim());
        if (!matched) {
            throw new BusinessException(AuthResultCode.CAPTCHA_INVALID);
        }
    }

    @Override
    public void assertNotLocked(Long tenantId, String loginType, String accountKey, String clientIp) {
        String resolvedIp = resolveEffectiveClientIp(clientIp);
        LoginLockedException ipLocked = checkIpLockIfActive(resolvedIp);
        if (ipLocked != null) {
            throw ipLocked;
        }
        String tenantIdStr = normalizeTenantId(tenantId);
        String effectiveLoginType = normalizeLoginType(loginType);
        String normalizedAccount = normalizeAccountKey(accountKey);
        if (StringUtils.hasText(normalizedAccount)
                && loginFailureLockService.isLocked(tenantIdStr, effectiveLoginType, normalizedAccount)) {
            throw buildAccountLockedException(tenantIdStr, effectiveLoginType, normalizedAccount);
        }
    }

    @Override
    public int recordLoginFailureOrThrowLock(Long tenantId, String loginType, String accountKey, String clientIp) {
        String tenantIdStr = normalizeTenantId(tenantId);
        String effectiveLoginType = normalizeLoginType(loginType);
        String normalizedAccount = normalizeAccountKey(accountKey);
        String resolvedIp = resolveEffectiveClientIp(clientIp);

        int remainRetryCount = loginFailureLockService.recordFailure(
                tenantIdStr, effectiveLoginType, normalizedAccount, resolvedIp
        );
        if (remainRetryCount <= 0) {
            LoginLockedException ipLocked = checkIpLockIfActive(resolvedIp);
            if (ipLocked != null) {
                throw ipLocked;
            }
            throw buildAccountLockedException(tenantIdStr, effectiveLoginType, normalizedAccount);
        }
        return remainRetryCount;
    }

    @Override
    public void clearLoginFailure(Long tenantId, String loginType, String accountKey) {
        String normalizedAccount = normalizeAccountKey(accountKey);
        if (!StringUtils.hasText(normalizedAccount)) {
            return;
        }
        loginFailureLockService.clearFailure(
                normalizeTenantId(tenantId),
                normalizeLoginType(loginType),
                normalizedAccount
        );
    }

    private String resolveEffectiveClientIp(String rawClientIp) {
        String normalized = loginFailureLockService.resolveClientIp(rawClientIp);
        if (StringUtils.hasText(normalized)) {
            return normalized.trim();
        }
        return StringUtils.hasText(rawClientIp) ? rawClientIp.trim() : null;
    }

    private LoginLockedException checkIpLockIfActive(String resolvedIp) {
        if (loginFailureLockService.isIpLocked(resolvedIp)) {
            return new LoginLockedException(
                    LoginLockedException.LOCK_TYPE_IP,
                    loginFailureLockService.getIpLockTime(resolvedIp)
            );
        }
        return null;
    }

    private LoginLockedException buildAccountLockedException(String tenantIdStr, String loginType, String accountKey) {
        return new LoginLockedException(
                LoginLockedException.LOCK_TYPE_ACCOUNT,
                loginFailureLockService.getDisableTime(tenantIdStr, loginType, accountKey)
        );
    }

    private static String normalizeTenantId(Long tenantId) {
        return tenantId != null ? String.valueOf(tenantId) : SolidConstants.PLATFORM_TENANT_ID_STR;
    }

    private static String normalizeLoginType(String loginType) {
        return StringUtils.hasText(loginType) ? loginType.trim() : SolidConstants.ADMIN_LOGIN_TYPE;
    }

    private static String normalizeAccountKey(String accountKey) {
        return accountKey != null ? accountKey.trim() : "";
    }
}
