package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.dto.RouteMenuDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;

import java.util.List;

/**
 * 角色、权限与路由菜单远程服务 Dubbo 3 Triple 薄门面，仅 1:1 委托至原生 {@link RemotePermissionService} 实现。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@DubboService
@RequiredArgsConstructor
public class RemotePermissionDubboFacade implements RemotePermissionService {

    private final RemotePermissionService remotePermissionService;

    @Override
    public List<String> getRoleKeysByUserId(Long tenantId, Long userId) {
        return remotePermissionService.getRoleKeysByUserId(tenantId, userId);
    }

    @Override
    public List<String> getPermissionsByRoleKey(Long tenantId, String roleKey) {
        return remotePermissionService.getPermissionsByRoleKey(tenantId, roleKey);
    }

    @Override
    public List<String> getDirectPermissionsByUserId(Long tenantId, Long userId) {
        return remotePermissionService.getDirectPermissionsByUserId(tenantId, userId);
    }

    @Override
    public List<RouteMenuDTO> getRouteMenusByUserId(
            Long ownerTenantId,
            Long effectiveTenantId,
            Long userId,
            boolean superAdmin,
            boolean tenantEnabled
    ) {
        return remotePermissionService.getRouteMenusByUserId(
                ownerTenantId, effectiveTenantId, userId, superAdmin, tenantEnabled);
    }

    @Override
    public ActorExecutionCheckDTO checkActorExecution(
            Long ownerTenantId,
            Long effectiveTenantId,
            Long userId,
            String requiredPermission
    ) {
        return remotePermissionService.checkActorExecution(
                ownerTenantId, effectiveTenantId, userId, requiredPermission);
    }
}
