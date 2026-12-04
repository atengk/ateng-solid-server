package io.github.atengk.solid.ext.sample;

import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.security.TenantAvailabilityInterceptor;
import io.github.atengk.solid.system.entity.SysUser;

/**
 * 架构守卫规则 18 反向自检样本集：分别校验扩展模块禁止反向依赖 {@code system} 实现、{@code auth} 与 {@code security}。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public final class ArchGuardExtViolationSamples {

    private ArchGuardExtViolationSamples() {
    }

    /**
     * 非法反向依赖系统实现包样本
     */
    public static final class ToSystemImpl {
        @SuppressWarnings("unused")
        private SysUser sysUser;
    }

    /**
     * 非法反向依赖认证实现包样本
     */
    public static final class ToAuth {
        @SuppressWarnings("unused")
        private AuthResultCode authResultCode;
    }

    /**
     * 非法反向依赖安全护栏实现包样本
     */
    public static final class ToSecurity {
        @SuppressWarnings("unused")
        private TenantAvailabilityInterceptor securityInterceptor;
    }
}
