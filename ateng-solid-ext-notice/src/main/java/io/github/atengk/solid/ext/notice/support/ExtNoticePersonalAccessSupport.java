package io.github.atengk.solid.ext.notice.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 通知个人侧与 SSE 实时通道共用的登录人归属租户（{@code ownerTenantId}）解析与套餐门禁裁决工具。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@RequiredArgsConstructor
public class ExtNoticePersonalAccessSupport {

    private static final String EXTENSION_ID = "notice";

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;

    /**
     * 解析并校验当前登录主体，并在多租户模式下按归属租户（非工作租户）核验通知扩展套餐权限。
     *
     * @return 登录人归属租户与用户主键上下文
     */
    public PersonalActor requireAuthenticatedOwnerWithPackageGate() {
        PersonalActor actor = requireAuthenticatedOwner();
        if (!isOwnerTenantPackageGranted(actor.ownerTenantId())) {
            throw new BusinessException(CommonResultCode.FORBIDDEN, "当前归属租户未开通通知公告扩展权限");
        }
        return actor;
    }

    /**
     * 仅解析当前管理端登录主体的真实归属租户与用户主键（严禁读取超管跨租户切换上下文）。
     *
     * @return 登录人归属租户与用户主键上下文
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

    /**
     * 核验指定归属租户在当前多租户模式下是否获准访问通知扩展（平台默认租户 {@code 0L} 恒定放行）。
     *
     * @param ownerTenantId 登录人归属租户主键
     * @return 获准访问返回 {@code true}
     */
    public boolean isOwnerTenantPackageGranted(Long ownerTenantId) {
        if (ownerTenantId == null) {
            return false;
        }
        SolidTenantProperties tenantProps = tenantPropertiesProvider.getIfAvailable();
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return true;
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)) {
            return true;
        }
        RemoteExtensionService remoteExtensionService = remoteExtensionServiceProvider.getIfAvailable();
        if (remoteExtensionService == null) {
            return false;
        }
        List<String> granted = remoteExtensionService.resolveTenantGrantedExtensions(
                ownerTenantId, List.of(EXTENSION_ID)
        );
        return !CollectionUtils.isEmpty(granted)
                && granted.stream().anyMatch(id -> EXTENSION_ID.equalsIgnoreCase(id));
    }

    private Long resolveOwnerTenantId() {
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        if (!StringUtils.hasText(rawTenantId)) {
            SolidTenantProperties tenantProps = tenantPropertiesProvider.getIfAvailable();
            if (tenantProps != null && !tenantProps.isEnabled()) {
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
     * 个人侧当前访问主体（锁定真实归属租户与当前用户）。
     *
     * @param ownerTenantId 归属租户主键
     * @param userId        用户主键
     */
    public record PersonalActor(Long ownerTenantId, Long userId) {
    }
}
