package io.github.atengk.solid.ext.workflow.controller;

import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * {@link WorkflowWebOperatorResolver} 工作流 Web 会话权限与超管解析单元测试。
 *
 * @author Ateng
 * @since 2026-12-16
 */
class WorkflowWebOperatorResolverTest {

    @Test
    @DisplayName("非 super_admin 租户管理员在 LoginUser.permissions 为空集时应通过 StpLogic 动态解析全部 6 项工作流权限")
    void shouldResolveAllPermissionsViaStpLogicWhenLoginUserPermissionsEmpty() {
        LoginUser tenantAdmin = LoginUser.builder()
                .userId("2001")
                .userAccount("tenant_admin_demo")
                .userName("租户管理员")
                .tenantId("1001")
                .roles(Set.of("tenant_admin"))
                .permissions(Collections.emptySet())
                .build();
        StpLogic stpLogic = spy(new StpLogic(SolidConstants.ADMIN_LOGIN_TYPE));
        List<String> dynamicPerms = List.of(
                "ext:workflow:definition",
                "ext:workflow:publish",
                "ext:workflow:start",
                "ext:workflow:approve",
                "ext:workflow:monitor",
                "ext:workflow:intervene"
        );
        doReturn(dynamicPerms).when(stpLogic).getPermissionList();

        WorkflowWebOperatorResolver resolver = buildResolver();
        TenantContextHolder.setTenantId("1001");
        try (MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            loginHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(tenantAdmin);
            loginHelper.when(() -> LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(false);
            loginHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(stpLogic);

            WorkflowOperatorContext ctx = resolver.resolveCurrentOperator();

            assertThat(ctx.superAdmin()).isFalse();
            assertThat(ctx.effectiveTenantId()).isEqualTo(1001L);
            assertThat(ctx.canDefinition()).isTrue();
            assertThat(ctx.canPublish()).isTrue();
            assertThat(ctx.canStart()).isTrue();
            assertThat(ctx.canApprove()).isTrue();
            assertThat(ctx.canMonitor()).isTrue();
            assertThat(ctx.canIntervene()).isTrue();
            verify(stpLogic, times(1)).getPermissionList();
        } finally {
            TenantContextHolder.clear();
        }
    }

    @Test
    @DisplayName("仅授予 ext:workflow:monitor 的角色应仅解析出 canMonitor=true 而其余权限为 false")
    void shouldResolvePartialPermissionsStrictlyViaStpLogic() {
        LoginUser monitorOnly = LoginUser.builder()
                .userId("2002")
                .userAccount("wf_auditor")
                .userName("流程审计员")
                .tenantId("1001")
                .roles(Set.of("auditor"))
                .permissions(Collections.emptySet())
                .build();
        StpLogic stpLogic = spy(new StpLogic(SolidConstants.ADMIN_LOGIN_TYPE));
        doReturn(List.of("ext:workflow:monitor")).when(stpLogic).getPermissionList();

        WorkflowWebOperatorResolver resolver = buildResolver();
        TenantContextHolder.setTenantId("1001");
        try (MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            loginHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(monitorOnly);
            loginHelper.when(() -> LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(false);
            loginHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(stpLogic);
            loginHelper.when(() -> LoginHelper.hasPermission(anyString(), anyString()))
                    .thenReturn(false);

            WorkflowOperatorContext ctx = resolver.resolveCurrentOperator();

            assertThat(ctx.canMonitor()).isTrue();
            assertThat(ctx.canIntervene()).isFalse();
            assertThat(ctx.canDefinition()).isFalse();
            assertThat(ctx.canPublish()).isFalse();
            assertThat(ctx.canStart()).isFalse();
            assertThat(ctx.canApprove()).isFalse();
        } finally {
            TenantContextHolder.clear();
        }
    }

    @Test
    @DisplayName("StpLogic.getPermissionList 包含通配符 *:*:* 时全部 6 项工作流权限均为 true")
    void shouldMatchWildcardPermissionViaStpLogic() {
        LoginUser wildcardUser = LoginUser.builder()
                .userId("2003")
                .userAccount("wf_wildcard")
                .userName("全权授权")
                .tenantId("1001")
                .roles(Set.of("ops_admin"))
                .permissions(Collections.emptySet())
                .build();
        StpLogic stpLogic = spy(new StpLogic(SolidConstants.ADMIN_LOGIN_TYPE));
        doReturn(List.of("*:*:*")).when(stpLogic).getPermissionList();

        WorkflowWebOperatorResolver resolver = buildResolver();
        TenantContextHolder.setTenantId("1001");
        try (MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            loginHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(wildcardUser);
            loginHelper.when(() -> LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(false);
            loginHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(stpLogic);

            WorkflowOperatorContext ctx = resolver.resolveCurrentOperator();

            assertThat(ctx.canDefinition()).isTrue();
            assertThat(ctx.canPublish()).isTrue();
            assertThat(ctx.canStart()).isTrue();
            assertThat(ctx.canApprove()).isTrue();
            assertThat(ctx.canMonitor()).isTrue();
            assertThat(ctx.canIntervene()).isTrue();
        } finally {
            TenantContextHolder.clear();
        }
    }

    @Test
    @DisplayName("super_admin 角色应直接全权限放行且不触发 LoginHelper.getStpLogic 调用")
    void shouldShortCircuitAllPermissionsForSuperAdmin() {
        LoginUser superAdmin = LoginUser.builder()
                .userId("1")
                .userAccount("superadmin")
                .userName("超级管理员")
                .tenantId("0")
                .roles(Set.of(SolidConstants.SUPER_ADMIN_ROLE))
                .permissions(Collections.emptySet())
                .build();

        WorkflowWebOperatorResolver resolver = buildResolver();
        TenantContextHolder.setTenantId("1001");
        try (MockedStatic<LoginHelper> loginHelper = mockStatic(LoginHelper.class)) {
            loginHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE))
                    .thenReturn(superAdmin);

            WorkflowOperatorContext ctx = resolver.resolveCurrentOperator();

            assertThat(ctx.superAdmin()).isTrue();
            assertThat(ctx.ownerTenantId()).isEqualTo(0L);
            assertThat(ctx.effectiveTenantId()).isEqualTo(1001L);
            assertThat(ctx.canDefinition()).isTrue();
            assertThat(ctx.canPublish()).isTrue();
            assertThat(ctx.canStart()).isTrue();
            assertThat(ctx.canApprove()).isTrue();
            assertThat(ctx.canMonitor()).isTrue();
            assertThat(ctx.canIntervene()).isTrue();
            loginHelper.verify(() -> LoginHelper.getStpLogic(anyString()), never());
        } finally {
            TenantContextHolder.clear();
        }
    }

    private static WorkflowWebOperatorResolver buildResolver() {
        SolidTenantProperties tenantProperties = new SolidTenantProperties();
        tenantProperties.setEnabled(true);
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("solidTenantProperties", tenantProperties);
        return new WorkflowWebOperatorResolver(beanFactory.getBeanProvider(SolidTenantProperties.class));
    }
}
