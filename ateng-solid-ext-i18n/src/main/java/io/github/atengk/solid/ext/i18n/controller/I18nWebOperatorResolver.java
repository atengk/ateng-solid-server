package io.github.atengk.solid.ext.i18n.controller;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.i18n.support.I18nOperatorContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 控制器层操作人与公开端租户身份解析器（将 Sa-Token 会话读取严格收口于 {@code controller} 包边界）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nWebOperatorResolver {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 构建控制器身份解析器。
     *
     * @param tenantPropertiesProvider 多租户配置属性提供器
     */
    public I18nWebOperatorResolver(ObjectProvider<SolidTenantProperties> tenantPropertiesProvider) {
        this.tenantPropertiesProvider = tenantPropertiesProvider;
    }

    /**
     * 解析管理端已登录操作人上下文（供写权限与平台非观察态硬校验使用）。
     *
     * @return 操作人上下文
     */
    public I18nOperatorContext resolveRequiredOperator() {
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        if (loginUser == null || !StringUtils.hasText(loginUser.getUserId())) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未获取到有效登录会话");
        }
        Long userId = parsePositiveLong(loginUser.getUserId());
        if (userId == null) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户身份");
        }
        Long workTenantId = requireEffectiveTenantId();
        Long ownerTenantId = parseNonNegativeLong(loginUser.getTenantId());
        if (ownerTenantId == null) {
            ownerTenantId = workTenantId;
        }
        String username = StringUtils.hasText(loginUser.getUserAccount())
                ? loginUser.getUserAccount().trim()
                : StringUtils.hasText(loginUser.getUserName())
                ? loginUser.getUserName().trim()
                : String.valueOf(userId);
        boolean superAdmin = loginUser.hasRole(SolidConstants.SUPER_ADMIN_ROLE)
                || LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE);
        return new I18nOperatorContext(workTenantId, ownerTenantId, userId, username, superAdmin);
    }

    /**
     * 解析公开 {@code /public/ext/i18n/bundle} 端点的可选生效租户主键。
     *
     * <p>匿名未登录请求恒定返回平台默认租户 {@code 0L}，忽略任何伪造的 {@code X-Tenant-Id}；
     * 已登录请求仅在超管观察态或本人归属租户范围内返回租户主键。</p>
     *
     * @return 安全的生效租户主键（匿名固定 {@code 0L}）
     */
    public Long resolveOptionalPublicTenantId() {
        LoginUser loginUser = resolveOptionalLoginUser();
        if (loginUser == null) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        Long ownerTenantId = parseNonNegativeLong(loginUser.getTenantId());
        Long safeOwnerTenant = ownerTenantId != null ? ownerTenantId : SolidConstants.PLATFORM_TENANT_ID;
        boolean superAdmin = loginUser.hasRole(SolidConstants.SUPER_ADMIN_ROLE)
                || LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE);

        Long contextTenantId = TenantContextHolder.getTenantIdAsLong();
        if (contextTenantId != null && contextTenantId >= SolidConstants.PLATFORM_TENANT_ID) {
            if (superAdmin || contextTenantId.equals(safeOwnerTenant)) {
                return contextTenantId;
            }
        }
        return safeOwnerTenant;
    }

    private LoginUser resolveOptionalLoginUser() {
        try {
            if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
                return null;
            }
            return LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        } catch (Exception ignored) {
            return null;
        }
    }

    private Long requireEffectiveTenantId() {
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        if (tenantId != null) {
            return tenantId;
        }
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前工作租户上下文");
    }

    private static Long parsePositiveLong(String raw) {
        Long value = parseNonNegativeLong(raw);
        return value != null && value > 0L ? value : null;
    }

    private static Long parseNonNegativeLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            return parsed >= 0L ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
