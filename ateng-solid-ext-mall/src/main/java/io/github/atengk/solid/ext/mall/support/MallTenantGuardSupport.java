package io.github.atengk.solid.ext.mall.support;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

/**
 * 商城多租户上下文解析与 {@code member + mall} 双套餐门禁校验支撑组件。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallTenantGuardSupport {

    /**
     * 前置会员扩展标识
     */
    public static final String EXTENSION_MEMBER = "member";

    /**
     * 当前商城扩展标识
     */
    public static final String EXTENSION_MALL = "mall";

    private static final List<String> REQUIRED_EXTENSIONS = List.of(EXTENSION_MEMBER, EXTENSION_MALL);

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;

    /**
     * 判断当前部署是否启用多租户模式。
     *
     * @return 开启多租户返回 {@code true}
     */
    public boolean isMultiTenantEnabled() {
        SolidTenantProperties properties = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        return properties != null && properties.isEnabled();
    }

    /**
     * 解析后台管理接口的有效租户 ID（单租户模式强制锁定平台租户 {@code 0}）。
     *
     * @return 当前后台操作有效租户 ID
     */
    public long resolveAdminTenantId() {
        if (!isMultiTenantEnabled()) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        return tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
    }

    /**
     * 解析公开只读浏览入口（{@code /app/mall/public/**}）的有效租户 ID 并校验双套餐门禁。
     * <p>
     * 已登录 C 端会员强制锁定其 {@code app} 会话归属租户并忽略外部 {@code X-Tenant-Id}；
     * 匿名游客按请求头 {@code X-Tenant-Id}（或当前上下文）受控解析；
     * 多租户开启且有效租户非 {@code 0} 时，强校验该租户同时获授 {@code member} 与 {@code mall}。
     * </p>
     *
     * @param requestedTenantIdHeader 可选请求头 {@code X-Tenant-Id}
     * @return 校验通过的有效租户 ID
     */
    public long resolvePublicTenantId(String requestedTenantIdHeader) {
        boolean multiTenant = isMultiTenantEnabled();
        long effectiveTenantId;
        if (LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)) {
            effectiveTenantId = multiTenant
                    ? parseSessionTenantId(LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE))
                    : SolidConstants.PLATFORM_TENANT_ID;
        } else {
            Long requested = parseOptionalTenantId(requestedTenantIdHeader);
            if (!multiTenant) {
                if (requested != null && !Objects.equals(requested, SolidConstants.PLATFORM_TENANT_ID)) {
                    throw new BusinessException(
                            SolidConstants.TENANT_UNAVAILABLE_CODE,
                            SolidConstants.TENANT_UNAVAILABLE_MSG
                    );
                }
                effectiveTenantId = SolidConstants.PLATFORM_TENANT_ID;
            } else if (requested != null) {
                effectiveTenantId = requested;
            } else {
                Long contextTenantId = TenantContextHolder.getTenantIdAsLong();
                effectiveTenantId = contextTenantId != null ? contextTenantId : SolidConstants.PLATFORM_TENANT_ID;
            }
        }
        assertTenantAvailableAndDoublePackageGranted(effectiveTenantId);
        return effectiveTenantId;
    }

    /**
     * 校验多租户模式下目标租户可用且同时获授 {@code member} 与 {@code mall} 双扩展套餐。
     *
     * @param effectiveTenantId 有效租户 ID
     */
    public void assertTenantAvailableAndDoublePackageGranted(long effectiveTenantId) {
        if (!isMultiTenantEnabled()) {
            return;
        }
        RemoteTenantService tenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (tenantService != null && !tenantService.isTenantAvailable(effectiveTenantId)) {
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
        if (effectiveTenantId == SolidConstants.PLATFORM_TENANT_ID) {
            return;
        }
        RemoteExtensionService extensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (extensionService == null) {
            throw new BusinessException(ExtMallResultCode.EXTENSION_NOT_GRANTED);
        }
        List<String> granted = extensionService.resolveTenantGrantedExtensions(effectiveTenantId, REQUIRED_EXTENSIONS);
        if (CollectionUtils.isEmpty(granted)
                || !granted.contains(EXTENSION_MEMBER)
                || !granted.contains(EXTENSION_MALL)) {
            throw new BusinessException(ExtMallResultCode.EXTENSION_NOT_GRANTED);
        }
    }

    private static long parseSessionTenantId(String rawTenantId) {
        if (!StringUtils.hasText(rawTenantId)) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        try {
            long parsed = Long.parseLong(rawTenantId.trim());
            if (parsed < 0) {
                throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
    }

    private static Long parseOptionalTenantId(String requestedTenantIdHeader) {
        if (!StringUtils.hasText(requestedTenantIdHeader)) {
            return null;
        }
        try {
            long parsed = Long.parseLong(requestedTenantIdHeader.trim());
            if (parsed < 0) {
                throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
    }
}
