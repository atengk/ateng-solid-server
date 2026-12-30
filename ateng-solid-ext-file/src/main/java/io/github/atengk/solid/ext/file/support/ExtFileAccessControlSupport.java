package io.github.atengk.solid.ext.file.support;

import cn.dev33.satoken.SaManager;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.file.autoconfigure.ExtFileAutoConfiguration;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 文件中心统一租户套餐门控、个人空间归属租户（{@code ownerTenantId}）解析与实时权限校验支撑。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtFileAccessControlSupport {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;

    /**
     * 解析当前生效工作租户并强制执行 {@code file} 扩展的租户套餐权限复核（管理台台账与治理端点专用）。
     *
     * @return 当前生效工作租户主键
     */
    public Long requireEffectiveTenantIdWithPackageGate() {
        Long tenantId = ExtFileContextSupport.requireEffectiveTenantId(
                tenantPropertiesProvider != null ? tenantPropertiesProvider.getIfAvailable() : null
        );
        assertTenantPackageGranted(tenantId);
        return tenantId;
    }

    /**
     * 解析当前登录员工的真实归属租户（无视平台超管跨租户观察态）与身份快照，并复核归属租户 {@code file} 套餐权限。
     *
     * @return 个人空间访问主体上下文
     */
    public PersonalActor requirePersonalActorWithPackageGate() {
        PersonalActor actor = requirePersonalActor();
        assertTenantPackageGranted(actor.ownerTenantId());
        return actor;
    }

    /**
     * 仅解析当前登录员工的真实归属租户与身份快照（严禁读取跨租户观察态工作租户）。
     *
     * @return 个人空间访问主体上下文
     */
    public PersonalActor requirePersonalActor() {
        if (!SaManager.getSaTokenContext().isValid()
                || !LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }
        Long ownerTenantId = resolveOwnerTenantId();
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        String userName = loginUser != null && StringUtils.hasText(loginUser.getUserAccount())
                ? loginUser.getUserAccount().trim()
                : (loginUser != null && StringUtils.hasText(loginUser.getUserName())
                ? loginUser.getUserName().trim()
                : String.valueOf(userId));
        return new PersonalActor(ownerTenantId, userId, userName);
    }

    /**
     * 核验目标租户是否已开通 {@code file} 扩展套餐权限；未开通时抛出 {@code 403 FORBIDDEN}。
     *
     * @param tenantId 目标租户主键
     */
    public void assertTenantPackageGranted(Long tenantId) {
        if (!isTenantPackageGranted(tenantId)) {
            throw new BusinessException(CommonResultCode.FORBIDDEN, "当前租户未开通文件中心扩展权限");
        }
    }

    /**
     * 判断目标租户是否获准使用 {@code file} 扩展（单租户关闭态与平台默认租户 {@code 0L} 恒定放行）。
     *
     * @param tenantId 目标租户主键
     * @return 获准访问返回 {@code true}
     */
    public boolean isTenantPackageGranted(Long tenantId) {
        if (tenantId == null) {
            return false;
        }
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return true;
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)) {
            return true;
        }
        RemoteExtensionService remoteExtensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (remoteExtensionService == null) {
            return false;
        }
        List<String> granted = remoteExtensionService.resolveTenantGrantedExtensions(
                tenantId, List.of(ExtFileAutoConfiguration.EXTENSION_ID)
        );
        return !CollectionUtils.isEmpty(granted)
                && granted.stream().anyMatch(id -> ExtFileAutoConfiguration.EXTENSION_ID.equalsIgnoreCase(id));
    }

    /**
     * 判断当前管理端登录主体是否持有指定权限码（自动兼容超级管理员全权限通配符与角色）。
     *
     * @param permission 权限码（例如 {@code ext:file:download}）
     * @return 持有该权限返回 {@code true}
     */
    public boolean hasAdminPermission(String permission) {
        if (!StringUtils.hasText(permission)
                || !SaManager.getSaTokenContext().isValid()
                || !LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            return false;
        }
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        if (loginUser != null) {
            if (loginUser.getRoles() != null && loginUser.getRoles().contains(SolidConstants.SUPER_ADMIN_ROLE)) {
                return true;
            }
            if (loginUser.hasPermission(permission) || loginUser.hasPermission("*:*:*")) {
                return true;
            }
        }
        try {
            return LoginHelper.hasPermission(SolidConstants.ADMIN_LOGIN_TYPE, permission);
        } catch (RuntimeException ignored) {
            return false;
        }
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
     * 个人空间访问主体快照（强锁定归属租户与当前用户）。
     *
     * @param ownerTenantId 登录人归属租户主键
     * @param userId        当前登录用户主键
     * @param userName      当前登录用户账号快照
     */
    public record PersonalActor(Long ownerTenantId, Long userId, String userName) {
    }
}
