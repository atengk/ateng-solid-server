package io.github.atengk.solid.ext.job.local.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 定时任务平台隔离守卫：严格核验登录主体真实归属租户 {@code ownerTenantId == 0L}，并免疫 {@code X-Tenant-Id} 观察态头污染。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class ExtJobLocalPlatformAccessSupport {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 校验当前管理端会话具备平台默认租户（{@code 0L}）真实归属身份并返回当前操作人用户主键。
     *
     * @return 平台管理员主体信息（真实归属租户恒为 {@code 0L}）
     */
    public PlatformActor requirePlatformAdmin() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }
        Long ownerTenantId = resolveOwnerTenantId();
        if (!SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)) {
            throw new BusinessException(CommonResultCode.FORBIDDEN, "定时任务管理仅限平台默认租户管理员操作");
        }
        return new PlatformActor(ownerTenantId, userId);
    }

    private Long resolveOwnerTenantId() {
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        if (!StringUtils.hasText(rawTenantId)) {
            SolidTenantProperties tenantProps = tenantPropertiesProvider.getIfAvailable();
            if (tenantProps == null || !tenantProps.isEnabled()) {
                return SolidConstants.PLATFORM_TENANT_ID;
            }
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户上下文无效");
        }
        try {
            return Long.parseLong(rawTenantId.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户标识格式无效", ex);
        }
    }

    /**
     * 已通过平台管理员守卫认证的主体快照。
     *
     * @param ownerTenantId 真实归属租户主键（恒为 {@code 0L}）
     * @param userId        用户主键
     */
    public record PlatformActor(Long ownerTenantId, Long userId) {
    }
}
