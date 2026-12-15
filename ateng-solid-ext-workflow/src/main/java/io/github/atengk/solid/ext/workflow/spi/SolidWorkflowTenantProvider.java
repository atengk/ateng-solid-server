package io.github.atengk.solid.ext.workflow.spi;

import io.github.atengk.boot.workflow.spi.WorkflowTenantProvider;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * {@code ext-workflow} 多租户上下文提供者 SPI 实现，
 * 优先读取 {@link WorkflowExecutionContextHolder} 显式定界租户，否则从当前生效租户上下文解析并输出规范字符串。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SolidWorkflowTenantProvider implements WorkflowTenantProvider {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    @Override
    public String getTenantId() {
        Long explicitTenantId = WorkflowExecutionContextHolder.getTenantId();
        if (explicitTenantId != null) {
            return String.valueOf(explicitTenantId);
        }
        SolidTenantProperties props = tenantPropertiesProvider != null ? tenantPropertiesProvider.getIfAvailable() : null;
        return String.valueOf(WorkflowContextSupport.requireEffectiveTenantId(props));
    }
}
