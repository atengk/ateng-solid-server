package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.dto.TenantSummaryDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;

import java.util.List;

/**
 * 租户认证与可用性远程服务 Dubbo 3 Triple 薄门面，仅 1:1 委托至原生 {@link RemoteTenantService} 实现。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@DubboService
@RequiredArgsConstructor
public class RemoteTenantDubboFacade implements RemoteTenantService {

    private final RemoteTenantService remoteTenantService;

    @Override
    public TenantAuthDTO getTenantByCode(String tenantCode) {
        return remoteTenantService.getTenantByCode(tenantCode);
    }

    @Override
    public TenantAuthDTO getTenantById(Long tenantId) {
        return remoteTenantService.getTenantById(tenantId);
    }

    @Override
    public boolean isTenantAvailable(Long tenantId) {
        return remoteTenantService.isTenantAvailable(tenantId);
    }

    @Override
    public List<Long> listAvailableTenantIds() {
        return remoteTenantService.listAvailableTenantIds();
    }

    @Override
    public List<TenantSummaryDTO> listAvailableTenants() {
        return remoteTenantService.listAvailableTenants();
    }
}
