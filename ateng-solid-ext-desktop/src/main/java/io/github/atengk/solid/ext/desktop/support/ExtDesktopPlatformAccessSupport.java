package io.github.atengk.solid.ext.desktop.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.desktop.result.ExtDesktopResultCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 桌面版本发布平台隔离守卫：严格核验登录主体真实归属租户 {@code ownerTenantId == 0L}，
 * 免疫 {@code X-Tenant-Id} 跨租户观察态头污染，非平台默认租户管理员一律拦截抛出 {@code 129013}。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtDesktopPlatformAccessSupport {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 校验当前管理端登录主体归属于平台默认租户（{@code 0L}）并返回操作人快照。
     *
     * @return 平台管理员主体快照
     * @throws BusinessException 未登录抛 {@code 401}，非平台默认租户抛 {@code 129013}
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
            throw new BusinessException(ExtDesktopResultCode.DESKTOP_RELEASE_PLATFORM_ONLY);
        }
        String username = resolveCurrentOperatorName();
        return new PlatformActor(ownerTenantId, userId, username);
    }

    /**
     * 提取当前管理端登录账号作为审计操作人名称（不可用时返回 {@code null}）。
     *
     * @return 操作人账号或 {@code null}
     */
    public String resolveCurrentOperatorName() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            return null;
        }
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        if (loginUser != null) {
            if (StringUtils.hasText(loginUser.getUserAccount())) {
                return loginUser.getUserAccount().trim();
            }
            if (StringUtils.hasText(loginUser.getUserName())) {
                return loginUser.getUserName().trim();
            }
        }
        String userId = LoginHelper.getUserId(SolidConstants.ADMIN_LOGIN_TYPE);
        return StringUtils.hasText(userId) ? userId.trim() : null;
    }

    private Long resolveOwnerTenantId() {
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        if (!StringUtils.hasText(rawTenantId)) {
            SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                    ? tenantPropertiesProvider.getIfAvailable()
                    : null;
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
     * 已通过平台隔离守卫认证的操作人快照。
     *
     * @param ownerTenantId 真实归属租户主键（恒为 {@code 0L}）
     * @param userId        用户主键
     * @param username      登录账号（可为空）
     */
    public record PlatformActor(Long ownerTenantId, Long userId, String username) {
    }
}
