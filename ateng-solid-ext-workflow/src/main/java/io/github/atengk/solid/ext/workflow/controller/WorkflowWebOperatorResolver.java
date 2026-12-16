package io.github.atengk.solid.ext.workflow.controller;

import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

/**
 * 工作流 Web 控制器层会话与操作租户身份解析器（将 Sa-Token 静态调用严格收口在 {@code controller} 包内部）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class WorkflowWebOperatorResolver {

    private static final String PERM_DEFINITION = "ext:workflow:definition";
    private static final String PERM_PUBLISH = "ext:workflow:publish";
    private static final String PERM_START = "ext:workflow:start";
    private static final String PERM_APPROVE = "ext:workflow:approve";
    private static final String PERM_MONITOR = "ext:workflow:monitor";
    private static final String PERM_INTERVENE = "ext:workflow:intervene";

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 解析当前管理端登录主体的标准化上下文（非控制器层严禁直接触碰 Web/Sa-Token 会话）。
     *
     * @return {@link WorkflowOperatorContext}
     */
    public WorkflowOperatorContext resolveCurrentOperator() {
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        if (loginUser == null || !StringUtils.hasText(loginUser.getUserId())) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未获取到有效登录会话");
        }
        Long userId = WorkflowContextSupport.parsePositiveLong(loginUser.getUserId());
        if (userId == null) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户身份");
        }
        Long effectiveTenantId = WorkflowContextSupport.requireEffectiveTenantId(
                tenantPropertiesProvider.getIfAvailable());
        Long ownerTenantId = WorkflowContextSupport.parseNonNegativeLong(loginUser.getTenantId());
        if (ownerTenantId == null) {
            ownerTenantId = effectiveTenantId;
        }
        String username = resolveUsername(loginUser, userId);
        boolean superAdmin = loginUser.hasRole(SolidConstants.SUPER_ADMIN_ROLE)
                || LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE);
        StpLogic stpLogic = superAdmin ? null : LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        List<String> dynamicPermissions = stpLogic != null
                ? safePermissions(stpLogic.getPermissionList())
                : Collections.emptyList();
        return new WorkflowOperatorContext(
                effectiveTenantId,
                ownerTenantId,
                userId,
                username,
                superAdmin,
                hasPermission(superAdmin, loginUser, stpLogic, dynamicPermissions, PERM_DEFINITION),
                hasPermission(superAdmin, loginUser, stpLogic, dynamicPermissions, PERM_PUBLISH),
                hasPermission(superAdmin, loginUser, stpLogic, dynamicPermissions, PERM_START),
                hasPermission(superAdmin, loginUser, stpLogic, dynamicPermissions, PERM_APPROVE),
                hasPermission(superAdmin, loginUser, stpLogic, dynamicPermissions, PERM_MONITOR),
                hasPermission(superAdmin, loginUser, stpLogic, dynamicPermissions, PERM_INTERVENE)
        );
    }

    private static boolean hasPermission(
            boolean superAdmin,
            LoginUser loginUser,
            StpLogic stpLogic,
            List<String> dynamicPermissions,
            String permission
    ) {
        if (superAdmin) {
            return true;
        }
        if (loginUser != null && loginUser.hasPermission(permission)) {
            return true;
        }
        if (stpLogic != null && !dynamicPermissions.isEmpty()
                && stpLogic.hasElement(dynamicPermissions, permission)) {
            return true;
        }
        return LoginHelper.hasPermission(SolidConstants.ADMIN_LOGIN_TYPE, permission);
    }

    private static List<String> safePermissions(List<String> permissions) {
        return permissions != null ? permissions : Collections.emptyList();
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
}
