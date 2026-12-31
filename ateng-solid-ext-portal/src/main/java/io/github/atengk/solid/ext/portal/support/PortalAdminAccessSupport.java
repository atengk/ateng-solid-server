package io.github.atengk.solid.ext.portal.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 门户管理端操作人身份与当前生效工作租户解析辅助组件（兼容平台超管受控切换视角，零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalAdminAccessSupport {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 解析当前管理端登录操作人与当前生效工作租户主键。
     *
     * @return 管理端操作人上下文快照
     */
    public AdminActor requireAdminActor() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }
        Long ownerTenantId = resolveOwnerTenantId();
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        Long effectiveTenantId;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            effectiveTenantId = SolidConstants.PLATFORM_TENANT_ID;
        } else {
            Long contextTenantId = TenantContextHolder.getTenantIdAsLong();
            effectiveTenantId = contextTenantId != null ? contextTenantId : ownerTenantId;
        }
        return new AdminActor(ownerTenantId, effectiveTenantId, userId, resolveAccountName(userId));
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

    private String resolveAccountName(Long fallbackUserId) {
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        if (loginUser != null) {
            if (StringUtils.hasText(loginUser.getUserAccount())) {
                return loginUser.getUserAccount().trim();
            }
            if (StringUtils.hasText(loginUser.getUserName())) {
                return loginUser.getUserName().trim();
            }
        }
        return String.valueOf(fallbackUserId);
    }

    /**
     * 管理端操作人上下文快照。
     *
     * @param ownerTenantId     登录人真实归属租户主键
     * @param effectiveTenantId 当前生效工作租户主键（单租户为 0，多租户允许超管切租户）
     * @param userId            当前登录员工用户主键
     * @param username          当前登录账号快照
     */
    public record AdminActor(
            Long ownerTenantId,
            Long effectiveTenantId,
            Long userId,
            String username
    ) {
    }
}
