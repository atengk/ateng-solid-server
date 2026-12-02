package io.github.atengk.solid.auth.service;

import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.support.ExtensionDescriptorSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.List;

/**
 * 单体模式默认 {@link ExtensionCatalogProvider} 实现，直接收集同进程容器扩展描述符并委派本地系统扩展契约。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Component
@RequiredArgsConstructor
public class MonolithExtensionCatalogProvider implements ExtensionCatalogProvider {

    private final ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;

    @Override
    public boolean isCloudMode() {
        return false;
    }

    @Override
    public List<ExtensionDescriptorDTO> listBeforeLoginDescriptors() {
        List<ExtensionDescriptorDTO> all = listAllDescriptors();
        if (all.isEmpty()) {
            return Collections.emptyList();
        }
        List<ExtensionDescriptorDTO> filtered = all.stream()
                .filter(ExtensionDescriptorDTO::isExposeBeforeLogin)
                .toList();
        return filtered.isEmpty() ? Collections.emptyList() : filtered;
    }

    @Override
    public List<ExtensionDescriptorDTO> listAllDescriptors() {
        return ExtensionDescriptorSupport.toDescriptorList(extensionDescriptorsProvider);
    }

    @Override
    public List<String> resolveTenantGrantedExtensions(Long ownerTenantId, List<String> candidateExtensionIds) {
        if (ownerTenantId == null || CollectionUtils.isEmpty(candidateExtensionIds)) {
            return Collections.emptyList();
        }
        RemoteExtensionService remoteExtensionService = remoteExtensionServiceProvider.getIfAvailable();
        if (remoteExtensionService == null) {
            return Collections.emptyList();
        }
        List<String> granted = remoteExtensionService.resolveTenantGrantedExtensions(ownerTenantId, candidateExtensionIds);
        return CollectionUtils.isEmpty(granted) ? Collections.emptyList() : granted;
    }
}
