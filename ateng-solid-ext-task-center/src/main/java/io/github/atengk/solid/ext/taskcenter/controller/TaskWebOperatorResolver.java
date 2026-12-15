package io.github.atengk.solid.ext.taskcenter.controller;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskOperatorContext;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 控制器层操作人与工作租户身份解析器，将 Sa-Token 会话读取严格收口于 {@code controller} 包边界之内。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class TaskWebOperatorResolver {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 解析当前请求登录主体的标准化上下文（严禁在非控制器包中直接调用会话静态方法）。
     *
     * @return 操作人及工作租户上下文
     */
    public TaskOperatorContext resolveCurrentOperator() {
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        if (loginUser == null || !StringUtils.hasText(loginUser.getUserId())) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未获取到有效登录会话");
        }
        Long userId = parsePositiveLong(loginUser.getUserId());
        if (userId == null) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户身份");
        }
        Long effectiveTenantId = TaskContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
        Long ownerTenantId = parseNonNegativeLong(loginUser.getTenantId());
        if (ownerTenantId == null) {
            ownerTenantId = effectiveTenantId;
        }
        String username = resolveUsername(loginUser, userId);
        boolean superAdmin = loginUser.hasRole(SolidConstants.SUPER_ADMIN_ROLE)
                || LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE);
        return new TaskOperatorContext(effectiveTenantId, ownerTenantId, userId, username, superAdmin);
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
