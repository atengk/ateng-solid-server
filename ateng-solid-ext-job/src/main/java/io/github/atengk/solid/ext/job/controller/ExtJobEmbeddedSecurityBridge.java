package io.github.atengk.solid.ext.job.controller;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.job.admin.exception.AdminPermissionDeniedException;
import io.github.atengk.job.admin.security.AtengJobAuthProvider;
import io.github.atengk.job.admin.security.JobPermission;
import io.github.atengk.job.admin.security.JobPrincipal;
import io.github.atengk.job.admin.security.TenantScopeResolver;
import io.github.atengk.job.core.model.TenantScope;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import io.github.atengk.solid.ext.job.support.ExtJobAccessResolver;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * 分布式任务调度扩展内嵌模式（{@code mode=embedded}）安全与多租户桥接适配器。
 * <p>
 * 归属于 Web 边界包 {@code controller}，负责将 {@link HttpServletRequest} 委派给零 Servlet 依赖的
 * {@link ExtJobAccessResolver}，使内嵌控制面与外接 BFF 代理严格共享同一套 Sa-Token 鉴权、
 * 业务租户可用性/套餐门控、六项权限映射与 {@code TenantScope × WorkerGroup} 二维隔离策略。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
public final class ExtJobEmbeddedSecurityBridge {

    /**
     * 内嵌控制台只读静态资源白名单（与外接代理及 Cloud 网关 {@code anonymous-only-paths} 严格对齐，零 {@code /api/**} 放行）
     */
    public static final Set<String> EMBEDDED_STATIC_WHITELIST_PATHS = Set.of(
            ExtJobConsoleProxyController.MOUNT_PREFIX,
            ExtJobConsoleProxyController.MOUNT_PREFIX + "/",
            ExtJobConsoleProxyController.MOUNT_PREFIX + "/index.html",
            ExtJobConsoleProxyController.MOUNT_PREFIX + "/favicon.svg",
            ExtJobConsoleProxyController.MOUNT_PREFIX + "/embed-sdk.js",
            ExtJobConsoleProxyController.MOUNT_PREFIX + "/assets/**"
    );

    private static final String CACHED_IDENTITY_ATTR = ExtJobEmbeddedSecurityBridge.class.getName() + ".IDENTITY";

    private ExtJobEmbeddedSecurityBridge() {
    }

    static ExtJobAccessResolver.ExtJobProxyIdentity resolveAndCacheIdentity(
            HttpServletRequest request,
            ExtJobAccessResolver accessResolver,
            SolidExtJobProperties properties
    ) {
        if (request != null) {
            Object cached = request.getAttribute(CACHED_IDENTITY_ATTR);
            if (cached instanceof ExtJobAccessResolver.ExtJobProxyIdentity identity) {
                return identity;
            }
        }
        String tenantHeaderName = properties.getConsole().resolveTenantHeaderName();
        String requestedHeader = request != null ? request.getHeader(tenantHeaderName) : null;
        String requestedParam = request != null ? request.getParameter("tenantId") : null;
        ExtJobAccessResolver.ExtJobProxyIdentity identity =
                accessResolver.resolveProxyIdentity(requestedHeader, requestedParam);
        if (request != null) {
            request.setAttribute(CACHED_IDENTITY_ATTR, identity);
        }
        return identity;
    }

    /**
     * 内嵌模式宿主鉴权 SPI 实现（替换上游默认 {@code AllowAllAtengJobAuthProvider}）。
     */
    @RequiredArgsConstructor
    public static final class SolidAtengJobAuthProvider implements AtengJobAuthProvider {

        private final ExtJobAccessResolver accessResolver;
        private final SolidExtJobProperties properties;

        @Override
        public String mode() {
            return "solid-satoken";
        }

        @Override
        public Optional<JobPrincipal> resolve(HttpServletRequest request) {
            if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
                return Optional.empty();
            }
            ExtJobAccessResolver.ExtJobProxyIdentity identity;
            try {
                identity = resolveAndCacheIdentity(request, accessResolver, properties);
            } catch (BusinessException ex) {
                if (CommonResultCode.UNAUTHORIZED.getCode().equals(ex.getCode())) {
                    return Optional.empty();
                }
                throw new AdminPermissionDeniedException(JobPermission.READ, ex.getMessage());
            }

            Set<JobPermission> permissions = EnumSet.noneOf(JobPermission.class);
            for (String code : identity.upstreamPermissions()) {
                JobPermission.fromCode(code).ifPresent(permissions::add);
            }
            if (permissions.isEmpty()) {
                throw new AdminPermissionDeniedException(JobPermission.READ, "缺少访问任务调度中心的必要操作权限");
            }
            return Optional.of(new JobPrincipal(
                    identity.userId(),
                    identity.userName(),
                    permissions,
                    Set.copyOf(identity.allowedWorkerGroups())
            ));
        }
    }

    /**
     * 内嵌模式宿主多租户域解析 SPI 实现（仅在 {@code ateng.solid.tenant.enabled=true} 时注册）。
     */
    @RequiredArgsConstructor
    public static final class SolidTenantScopeResolver implements TenantScopeResolver {

        private final ExtJobAccessResolver accessResolver;
        private final SolidExtJobProperties properties;

        @Override
        public TenantScope resolve(HttpServletRequest request, JobPrincipal principal) {
            ExtJobAccessResolver.ExtJobProxyIdentity identity =
                    resolveAndCacheIdentity(request, accessResolver, properties);
            return TenantScope.of(identity.hostTenantScope());
        }

        @Override
        public Set<String> availableTenants(HttpServletRequest request, JobPrincipal principal) {
            ExtJobAccessResolver.ExtJobProxyIdentity identity =
                    resolveAndCacheIdentity(request, accessResolver, properties);
            if (identity.availableTenants() == null || identity.availableTenants().isEmpty()) {
                return Set.of();
            }
            return new LinkedHashSet<>(identity.availableTenants());
        }
    }
}
