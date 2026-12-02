package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;

import java.util.List;

/**
 * 可插拔扩展元数据与租户套餐裁决远程服务 Dubbo 3 Triple 薄门面，仅 1:1 委托至原生 {@link RemoteExtensionService} 实现。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@DubboService
@RequiredArgsConstructor
public class RemoteExtensionDubboFacade implements RemoteExtensionService {

    private final RemoteExtensionService remoteExtensionService;

    @Override
    public List<ExtensionDescriptorDTO> listSystemExtensions() {
        return remoteExtensionService.listSystemExtensions();
    }

    @Override
    public List<String> resolveTenantGrantedExtensions(Long ownerTenantId, List<String> candidateExtensionIds) {
        return remoteExtensionService.resolveTenantGrantedExtensions(ownerTenantId, candidateExtensionIds);
    }
}
