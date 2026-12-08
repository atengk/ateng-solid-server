package io.github.atengk.solid.ext.auth.social.storage.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 个人中心社交账号绑定归属主体解析支撑，强制锁定当前管理端登录主体的真实归属租户（{@code ownerTenantId}）
 * 与本人用户主键，严禁读取超级管理员跨租户观察态上下文头。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class SocialBindingPersonalAccessSupport {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 解析并校验当前登录管理端主体及其真实归属租户。
     *
     * @return 登录主体真实归属租户与用户主键
     */
    public PersonalActor requireAuthenticatedOwner() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }
        Long ownerTenantId = resolveOwnerTenantId();
        return new PersonalActor(ownerTenantId, userId);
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
     * 个人中心社交绑定访问主体（锁定真实归属租户与当前用户主键）。
     *
     * @param ownerTenantId 真实归属租户主键
     * @param userId        当前登录用户主键
     */
    public record PersonalActor(Long ownerTenantId, Long userId) {
    }
}
