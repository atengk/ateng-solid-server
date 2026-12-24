package io.github.atengk.solid.security;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.spi.TenantHeaderSwitchValidator;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.Objects;

/**
 * 多端租户请求头（{@code X-Tenant-Id}）可用性校验 SPI 实现：
 * <ul>
 *     <li>匿名请求：仅放行 C 端 {@code "app"} 体系进入校验分支，校验非负数字 ID 及当前多租户模式可用性，
 *     任一失败统一抛出 {@code 101005}；管理端与其他未授权体系维持 {@code 100002} 硬拒绝。</li>
 *     <li>已登录请求：沿用平台超管受控切租户语义，失败统一抛出 {@code 100002} 且绝不注销原会话。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-11-25
 */
@RequiredArgsConstructor
public class TenantHeaderSwitchValidatorImpl implements TenantHeaderSwitchValidator {

    private final RemoteTenantService remoteTenantService;
    private final SolidTenantProperties tenantProperties;

    @Override
    public boolean validate(String targetTenantId, String currentTenantId, String loginType, boolean anonymous) {
        if (anonymous) {
            if (!SolidConstants.APP_LOGIN_TYPE.equals(loginType)) {
                throw new BusinessException(CommonBizResultCode.INVALID_TENANT_SWITCH);
            }
            return validateAppAnonymousTenant(targetTenantId);
        }
        Long tenantId = parseNonNegativeTenantId(targetTenantId);
        if (tenantId == null || !isTenantAllowedInCurrentMode(tenantId)) {
            throw new BusinessException(CommonBizResultCode.INVALID_TENANT_SWITCH);
        }
        return true;
    }

    private boolean validateAppAnonymousTenant(String targetTenantId) {
        Long tenantId = parseNonNegativeTenantId(targetTenantId);
        if (tenantId == null || !isTenantAllowedInCurrentMode(tenantId)) {
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
        return true;
    }

    private boolean isTenantAllowedInCurrentMode(Long tenantId) {
        boolean multiTenantEnabled = tenantProperties != null && tenantProperties.isEnabled();
        if (!multiTenantEnabled && !Objects.equals(tenantId, SolidConstants.PLATFORM_TENANT_ID)) {
            return false;
        }
        return remoteTenantService.isTenantAvailable(tenantId);
    }

    private static Long parseNonNegativeTenantId(String targetTenantId) {
        if (!StringUtils.hasText(targetTenantId)) {
            return null;
        }
        try {
            long parsed = Long.parseLong(targetTenantId.trim());
            return parsed < 0 ? null : parsed;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
