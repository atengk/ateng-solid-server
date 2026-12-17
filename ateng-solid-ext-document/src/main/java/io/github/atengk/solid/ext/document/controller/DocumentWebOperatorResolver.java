package io.github.atengk.solid.ext.document.controller;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 控制器层操作人与工作租户身份解析器（将 Sa-Token 会话读取严格收口于 {@code controller} 包边界内）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class DocumentWebOperatorResolver {

    private static final String EXTENSION_ID = "document";

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;

    /**
     * 解析当前请求登录主体的标准化上下文，并核验归属租户套餐是否获准开通 {@code document} 扩展。
     *
     * @return 操作人与工作租户上下文
     */
    public DocumentOperatorContext resolveCurrentOperator() {
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        if (loginUser == null || !StringUtils.hasText(loginUser.getUserId())) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未获取到有效登录会话");
        }
        Long userId = parsePositiveLong(loginUser.getUserId());
        if (userId == null) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户身份");
        }
        Long workTenantId = DocumentContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
        Long ownerTenantId = parseNonNegativeLong(loginUser.getTenantId());
        if (ownerTenantId == null) {
            ownerTenantId = workTenantId;
        }
        assertOwnerTenantPackageGranted(ownerTenantId);
        String username = resolveUsername(loginUser, userId);
        String nickname = resolveNickname(loginUser, username);
        boolean superAdmin = loginUser.hasRole(SolidConstants.SUPER_ADMIN_ROLE)
                || LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE);
        return new DocumentOperatorContext(workTenantId, ownerTenantId, userId, username, nickname, superAdmin);
    }

    private void assertOwnerTenantPackageGranted(Long ownerTenantId) {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return;
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)) {
            return;
        }
        RemoteExtensionService remoteExtensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (remoteExtensionService == null) {
            throw new BusinessException(CommonResultCode.FORBIDDEN, "当前归属租户未开通文档中心扩展权限");
        }
        List<String> granted = remoteExtensionService.resolveTenantGrantedExtensions(
                ownerTenantId, List.of(EXTENSION_ID)
        );
        boolean matched = !CollectionUtils.isEmpty(granted)
                && granted.stream().anyMatch(EXTENSION_ID::equalsIgnoreCase);
        if (!matched) {
            throw new BusinessException(CommonResultCode.FORBIDDEN, "当前归属租户未开通文档中心扩展权限");
        }
    }

    private static String resolveUsername(LoginUser loginUser, Long userId) {
        if (StringUtils.hasText(loginUser.getUserAccount())) {
            return loginUser.getUserAccount().trim();
        }
        if (StringUtils.hasText(loginUser.getUserName())) {
            return loginUser.getUserName().trim();
        }
        return String.valueOf(userId);
    }

    private static String resolveNickname(LoginUser loginUser, String fallbackUsername) {
        if (StringUtils.hasText(loginUser.getUserName())) {
            return loginUser.getUserName().trim();
        }
        return fallbackUsername;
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
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
