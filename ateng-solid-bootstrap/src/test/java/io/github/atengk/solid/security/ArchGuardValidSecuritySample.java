package io.github.atengk.solid.security;

import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;

/**
 * 架构守卫规则 16 与 17 正向自检样本：安全护栏模块仅依赖 {@code common} 与 {@code system-api}，应当放行。
 *
 * @author Ateng
 * @since 2026-11-29
 */
public final class ArchGuardValidSecuritySample {

    @SuppressWarnings("unused")
    private RemoteAuditLogService auditLogService;

    public int unavailableCode() {
        return SolidConstants.TENANT_UNAVAILABLE_CODE;
    }
}
