package io.github.atengk.solid.ext.job.local.support;

import io.github.atengk.boot.job.local.tenant.TenantProvider;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 底座 {@link TenantProvider} 桥接实现：单租户关闭态直接返回平台默认租户 {@code "0"}，多租户开启态实时委托可用租户契约。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class SolidTenantProvider implements TenantProvider {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;

    @Override
    public List<String> getTenantIds() {
        SolidTenantProperties tenantProperties = tenantPropertiesProvider.getIfAvailable();
        if (tenantProperties == null || !tenantProperties.isEnabled()) {
            return List.of(SolidConstants.PLATFORM_TENANT_ID_STR);
        }
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider.getIfAvailable();
        if (remoteTenantService == null) {
            return Collections.emptyList();
        }
        List<Long> tenantIds = remoteTenantService.listAvailableTenantIds();
        if (CollectionUtils.isEmpty(tenantIds)) {
            return Collections.emptyList();
        }
        Set<String> result = new LinkedHashSet<>(tenantIds.size());
        for (Long tenantId : tenantIds) {
            if (tenantId != null) {
                result.add(String.valueOf(tenantId));
            }
        }
        return result.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(result));
    }
}
