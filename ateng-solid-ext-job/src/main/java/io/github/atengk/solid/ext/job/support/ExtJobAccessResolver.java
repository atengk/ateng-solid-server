package io.github.atengk.solid.ext.job.support;

import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.job.core.model.TenantScope;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.job.enums.ExtJobResultCode;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 分布式任务调度扩展（{@code ext-job}）受权主体、二维隔离作用域与租户套餐实时裁决解析器（零 Servlet 依赖）。
 * <p>
 * 主流程职责：
 * 1. 从管理端 Sa-Token 会话提取真实登录主体与归属租户 {@code ownerTenantId}；
 * 2. 在多租户开启时实时复核业务租户可用性（{@link RemoteTenantService#isTenantAvailable}）与租户套餐授权
 *    （{@link RemoteExtensionService#resolveTenantGrantedExtensions}）；
 * 3. 将宿主 {@code ext:job:*} 权限 1:1 映射为上游 {@code ateng-job:*} 权限原子，并在单租户态或非平台主体下
 *    强制剥离 {@code ateng-job:tenant:admin}；
 * 4. 实施 {@code TenantScope × WorkerGroup} 二维硬隔离：防伪造校验 {@code X-Ateng-Job-Tenant} 与查询参数 {@code tenantId}，
 *    为平台跨租户管理员动态组装 {@code X-Forwarded-Available-Tenants}（最多 500 条），并收窄普通租户工作组数据域。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
@RequiredArgsConstructor
public class ExtJobAccessResolver {

    /**
     * 扩展唯一标识（与 {@code SolidExtensionDescriptor#getExtensionId()} 对齐）
     */
    public static final String EXTENSION_ID = "job";

    /**
     * 透传至上游 {@code X-Forwarded-Available-Tenants} 的租户条数硬上限（与上游 #167 保持一致）
     */
    public static final int MAX_FORWARDED_AVAILABLE_TENANTS = 500;

    private final SolidExtJobProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;

    /**
     * 解析当前管理端操作人快照并完成租户可用性、套餐授权与权限映射（供 {@code /meta} 接口复用）。
     *
     * @return 已核验通过的操作人上下文快照
     */
    public ExtJobActorSnapshot resolveCurrentActor() {
        // 1. 强校验管理端会话与操作人主键
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }

        boolean multiTenantEnabled = isMultiTenantEnabled();
        Long ownerTenantId = resolveOwnerTenantId(loginUser, multiTenantEnabled);
        boolean platformOwner = SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId);

        // 2. 多租户下实时核验非平台业务租户的可用状态与套餐是否开通 job 扩展
        if (multiTenantEnabled && !platformOwner) {
            assertBusinessTenantAvailable(ownerTenantId);
            assertTenantPackageGranted(ownerTenantId);
        }

        // 3. 映射六项权限原子；仅多租户开启且真实归属平台租户 0 的主体才允许持有 ateng-job:tenant:admin
        boolean superAdmin = isSuperAdmin(loginUser);
        StpLogic adminLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        List<String> solidPermissions = new ArrayList<>(6);
        List<String> upstreamPermissions = new ArrayList<>(6);
        for (ExtJobPermissionMapping mapping : ExtJobPermissionMapping.ALL) {
            if (mapping.isPlatformOnly() && (!multiTenantEnabled || !platformOwner)) {
                continue;
            }
            if (hasSolidPermission(superAdmin, adminLogic, loginUser, mapping.getSolidCode())) {
                solidPermissions.add(mapping.getSolidCode());
                upstreamPermissions.add(mapping.getUpstreamCode());
            }
        }

        boolean canSwitchTenant = multiTenantEnabled
                && platformOwner
                && upstreamPermissions.contains(ExtJobPermissionMapping.TENANT_ADMIN.getUpstreamCode());

        // 4. 计算宿主租户域与进入页面时的初始推荐调度域（支持平台跨租户管理员沿用顶栏工作租户）
        String hostTenantScope = multiTenantEnabled ? String.valueOf(ownerTenantId) : TenantScope.DEFAULT_ID;
        String initialTenantScope = resolveInitialTenantScope(multiTenantEnabled, hostTenantScope, canSwitchTenant);
        List<String> allowedWorkerGroups = resolveAllowedWorkerGroups(platformOwner, superAdmin);

        String asciiUserName = resolveHeaderSafeUserName(loginUser, userId);

        return new ExtJobActorSnapshot(
                userId,
                asciiUserName,
                ownerTenantId,
                platformOwner,
                superAdmin,
                multiTenantEnabled,
                canSwitchTenant,
                hostTenantScope,
                initialTenantScope,
                List.copyOf(solidPermissions),
                List.copyOf(upstreamPermissions),
                allowedWorkerGroups
        );
    }

    /**
     * 为控制面 API / SSE 反向代理请求解析完整的可信透传身份与二维隔离作用域。
     *
     * @param requestedTenantHeader 客户端请求头中传入的独立调度租户标识（可能为 {@code null}）
     * @param requestedTenantParam  客户端查询串中传入的 {@code tenantId} 参数（可能为 {@code null}）
     * @return 可直接写入上游可信代理头的身份快照
     */
    public ExtJobProxyIdentity resolveProxyIdentity(String requestedTenantHeader, String requestedTenantParam) {
        ExtJobActorSnapshot actor = resolveCurrentActor();

        // 至少须持有一项 ext:job:* 权限，阻止无权登录用户探测 /api/v1/bootstrap
        if (actor.upstreamPermissions().isEmpty()) {
            throw new BusinessException(ExtJobResultCode.PERMISSION_DENIED);
        }

        String requestedTenant = mergeRequestedTenant(requestedTenantHeader, requestedTenantParam);
        String effectiveTenantScope = resolveEffectiveTenantScope(actor, requestedTenant);
        List<String> availableTenants = actor.canSwitchTenant()
                ? resolveDynamicAvailableTenants(actor.hostTenantScope(), effectiveTenantScope)
                : List.of();

        return new ExtJobProxyIdentity(
                String.valueOf(actor.userId()),
                actor.headerSafeUserName(),
                actor.upstreamPermissions(),
                actor.allowedWorkerGroups(),
                actor.hostTenantScope(),
                effectiveTenantScope,
                availableTenants
        );
    }

    private String resolveInitialTenantScope(boolean multiTenantEnabled,
                                             String hostTenantScope,
                                             boolean canSwitchTenant) {
        if (!multiTenantEnabled) {
            return TenantScope.DEFAULT_ID;
        }
        if (!canSwitchTenant) {
            return hostTenantScope;
        }
        Long contextTenantId = TenantContextHolder.getTenantIdAsLong();
        if (contextTenantId == null || contextTenantId < 0L || SolidConstants.PLATFORM_TENANT_ID.equals(contextTenantId)) {
            return hostTenantScope;
        }
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (remoteTenantService != null && remoteTenantService.isTenantAvailable(contextTenantId)) {
            return String.valueOf(contextTenantId);
        }
        return hostTenantScope;
    }

    private String mergeRequestedTenant(String headerValue, String paramValue) {
        String normalizedHeader = normalizeOptionalTenantToken(headerValue);
        String normalizedParam = normalizeOptionalTenantToken(paramValue);
        if (normalizedHeader != null && normalizedParam != null && !normalizedHeader.equals(normalizedParam)) {
            throw new BusinessException(ExtJobResultCode.TENANT_SCOPE_FORBIDDEN, "请求头与查询参数指定的调度租户不一致");
        }
        return normalizedHeader != null ? normalizedHeader : normalizedParam;
    }

    private String resolveEffectiveTenantScope(ExtJobActorSnapshot actor, String requestedTenant) {
        if (requestedTenant == null || requestedTenant.equals(actor.hostTenantScope())) {
            return actor.hostTenantScope();
        }
        // 单租户模式仅允许 default 域
        if (!actor.multiTenantEnabled()) {
            throw new BusinessException(ExtJobResultCode.TENANT_SCOPE_FORBIDDEN, "单租户模式仅允许访问 default 调度域");
        }
        // 普通业务租户或无跨租户管理权的平台操作员严禁切出自身归属租户
        if (!actor.canSwitchTenant()) {
            throw new BusinessException(ExtJobResultCode.TENANT_SCOPE_FORBIDDEN, "当前账号无权切换至其他租户调度域");
        }
        if (TenantScope.GLOBAL_ID.equals(requestedTenant)) {
            return TenantScope.GLOBAL_ID;
        }
        Long targetTenantId = parseNonNegativeLong(requestedTenant);
        if (targetTenantId == null) {
            throw new BusinessException(ExtJobResultCode.TENANT_SCOPE_FORBIDDEN, "目标调度租户标识格式不合法");
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(targetTenantId)) {
            return SolidConstants.PLATFORM_TENANT_ID_STR;
        }
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (remoteTenantService == null || !remoteTenantService.isTenantAvailable(targetTenantId)) {
            throw new BusinessException(ExtJobResultCode.TARGET_TENANT_UNAVAILABLE);
        }
        return String.valueOf(targetTenantId);
    }

    private List<String> resolveDynamicAvailableTenants(String hostTenantScope, String effectiveTenantScope) {
        Set<String> tenants = new LinkedHashSet<>();
        tenants.add(hostTenantScope);
        if (StringUtils.hasText(effectiveTenantScope) && !TenantScope.GLOBAL_ID.equals(effectiveTenantScope)) {
            tenants.add(effectiveTenantScope);
        }
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (remoteTenantService != null) {
            List<Long> ids = remoteTenantService.listAvailableTenantIds();
            if (ids != null) {
                for (Long id : ids) {
                    if (id == null || id < 0L) {
                        continue;
                    }
                    if (tenants.size() >= MAX_FORWARDED_AVAILABLE_TENANTS) {
                        break;
                    }
                    tenants.add(String.valueOf(id));
                }
            }
        }
        return List.copyOf(tenants);
    }

    private List<String> resolveAllowedWorkerGroups(boolean platformOwner, boolean superAdmin) {
        SolidExtJobProperties.ConsoleProperties console = properties != null ? properties.getConsole() : null;
        if (platformOwner && superAdmin) {
            List<String> configured = cleanNonBlankList(console != null ? console.getPlatformAllowedWorkerGroups() : null);
            // 平台超管未显式收窄时返回空列表（代表上游不限制工作组，便于全局观测）
            return configured;
        }
        List<String> tenantGroups = cleanNonBlankList(console != null ? console.getTenantAllowedWorkerGroups() : null);
        if (!tenantGroups.isEmpty()) {
            return tenantGroups;
        }
        String defaultGroup = properties != null
                ? properties.resolveEffectiveWorkerGroup()
                : SolidExtJobProperties.DEFAULT_WORKER_GROUP;
        return List.of(defaultGroup);
    }

    private void assertBusinessTenantAvailable(Long ownerTenantId) {
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (remoteTenantService == null || !remoteTenantService.isTenantAvailable(ownerTenantId)) {
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
    }

    private void assertTenantPackageGranted(Long ownerTenantId) {
        RemoteExtensionService remoteExtensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (remoteExtensionService == null) {
            throw new BusinessException(ExtJobResultCode.TENANT_PACKAGE_NOT_GRANTED);
        }
        List<String> granted = remoteExtensionService.resolveTenantGrantedExtensions(
                ownerTenantId, List.of(EXTENSION_ID)
        );
        boolean matched = !CollectionUtils.isEmpty(granted)
                && granted.stream().anyMatch(EXTENSION_ID::equalsIgnoreCase);
        if (!matched) {
            throw new BusinessException(ExtJobResultCode.TENANT_PACKAGE_NOT_GRANTED);
        }
    }

    private boolean isMultiTenantEnabled() {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        return tenantProps != null && tenantProps.isEnabled();
    }

    private Long resolveOwnerTenantId(LoginUser loginUser, boolean multiTenantEnabled) {
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        if (!StringUtils.hasText(rawTenantId) && loginUser != null) {
            rawTenantId = loginUser.getTenantId();
        }
        if (!StringUtils.hasText(rawTenantId)) {
            if (!multiTenantEnabled) {
                return SolidConstants.PLATFORM_TENANT_ID;
            }
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户上下文无效");
        }
        Long parsed = parseNonNegativeLong(rawTenantId);
        if (parsed == null) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户标识格式无效");
        }
        return parsed;
    }

    private static boolean isSuperAdmin(LoginUser loginUser) {
        return (loginUser != null && loginUser.hasRole(SolidConstants.SUPER_ADMIN_ROLE))
                || LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE);
    }

    private static boolean hasSolidPermission(boolean superAdmin,
                                              StpLogic adminLogic,
                                              LoginUser loginUser,
                                              String permissionCode) {
        if (superAdmin) {
            return true;
        }
        try {
            if (adminLogic != null && adminLogic.hasPermission(permissionCode)) {
                return true;
            }
        } catch (RuntimeException ignored) {
            // 测试或轻量会话环境未装配 StpInterface 时退回读取 LoginUser 权限集合
        }
        if (loginUser != null && loginUser.getPermissions() != null) {
            return loginUser.getPermissions().contains("*:*:*")
                    || loginUser.getPermissions().contains("ext:job:*")
                    || loginUser.getPermissions().contains(permissionCode);
        }
        return false;
    }

    /**
     * 净化并生成符合 RFC 7230 HTTP 头字符集约束的展示名，防止中文字符触发 JDK HttpClient 非法头值异常。
     */
    private static String resolveHeaderSafeUserName(LoginUser loginUser, Long fallbackUserId) {
        if (loginUser != null) {
            String account = sanitizeAsciiHeaderValue(loginUser.getUserAccount());
            if (account != null) {
                return account;
            }
            String userName = sanitizeAsciiHeaderValue(loginUser.getUserName());
            if (userName != null) {
                return userName;
            }
        }
        return "user-" + fallbackUserId;
    }

    static String sanitizeAsciiHeaderValue(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 128) {
            trimmed = trimmed.substring(0, 128);
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch < 0x20 || ch > 0x7E) {
                return null;
            }
        }
        return trimmed;
    }

    private static String normalizeOptionalTenantToken(String raw) {
        if (raw == null) {
            return null;
        }
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                throw new BusinessException(ExtJobResultCode.TENANT_SCOPE_FORBIDDEN, "调度租户标识包含非法控制字符");
            }
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Long parseNonNegativeLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            long value = Long.parseLong(raw.trim());
            return value >= 0L ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static List<String> cleanNonBlankList(List<String> source) {
        if (CollectionUtils.isEmpty(source)) {
            return List.of();
        }
        Set<String> cleaned = new LinkedHashSet<>();
        for (String item : source) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            for (String segment : item.split(",")) {
                String trimmed = segment.trim();
                if (!trimmed.isEmpty()) {
                    cleaned.add(trimmed);
                }
            }
        }
        return List.copyOf(cleaned);
    }

    /**
     * 已通过身份、租户与套餐核验的操作人快照。
     */
    public record ExtJobActorSnapshot(
            Long userId,
            String headerSafeUserName,
            Long ownerTenantId,
            boolean platformOwner,
            boolean superAdmin,
            boolean multiTenantEnabled,
            boolean canSwitchTenant,
            String hostTenantScope,
            String initialTenantScope,
            List<String> solidPermissions,
            List<String> upstreamPermissions,
            List<String> allowedWorkerGroups
    ) {
    }

    /**
     * 供受权控制台代理写入上游可信头的完整身份与数据域声明。
     */
    public record ExtJobProxyIdentity(
            String userId,
            String userName,
            List<String> upstreamPermissions,
            List<String> allowedWorkerGroups,
            String hostTenantScope,
            String effectiveTenantScope,
            List<String> availableTenants
    ) {
    }
}
