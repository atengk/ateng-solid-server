package io.github.atengk.solid.ext.workspace.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 个人效率工作空间身份与真实归属租户解析组件：仅解析管理端登录会话自身归属租户（{@code ownerTenantId}）
 * 与当前员工主键（{@code userId}），彻底免疫平台超管跨租户观察态 {@code X-Tenant-Id} 请求头污染。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtWorkspaceAccessSupport {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 解析并校验当前登录员工的真实归属租户与身份快照。
     *
     * @return 当前员工归属租户、主键与审计操作人快照
     * @throws BusinessException 未登录或会话租户上下文无效时抛 {@code 401}
     */
    public WorkspaceActor requireAuthenticatedOwner() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }
        Long ownerTenantId = resolveOwnerTenantId();
        String operatorName = resolveOperatorName(userId);
        return new WorkspaceActor(ownerTenantId, userId, operatorName);
    }

    private Long resolveOwnerTenantId() {
        // 严格读取 Sa-Token 登录会话签发的真实归属租户，绝不读取可能被 X-Tenant-Id 切换的 TenantContextHolder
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

    private String resolveOperatorName(Long fallbackUserId) {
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
     * 当前登录员工在工作空间内的隔离主体快照。
     *
     * @param ownerTenantId 真实归属租户主键（免疫超管观察态）
     * @param userId        当前员工用户主键
     * @param operatorName  审计操作人账号名
     */
    public record WorkspaceActor(Long ownerTenantId, Long userId, String operatorName) {
    }
}
