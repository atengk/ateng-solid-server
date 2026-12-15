package io.github.atengk.solid.ext.sso.server.storage.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * {@code ext-sso-server-storage} 访问主体与租户视角解析支撑。
 * <p>
 * 个人中心「已授权应用」严格绑定登录主体真实 {@code ownerTenantId}（免疫超管 {@code X-Tenant-Id} 观察态）；
 * 管理台客户端与授权记录按生效工作租户隔离；平台 JWK 密钥管理严格要求归属与生效租户均为平台默认租户 {@code 0}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SsoStorageAccessSupport {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 解析当前已登录管理端主体及其真实归属租户。
     *
     * @return 登录主体真实归属租户与用户主键
     */
    public OwnerActor requireAuthenticatedOwner() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }
        return new OwnerActor(resolveOwnerTenantId(), userId);
    }

    /**
     * 解析当前管理台操作主体的归属租户与生效工作租户。
     *
     * @return 管理台操作上下文
     */
    public AdminActor requireAdminActor() {
        OwnerActor owner = requireAuthenticatedOwner();
        Long contextTenantId = TenantContextHolder.getTenantIdAsLong();
        Long effectiveTenantId = contextTenantId != null ? contextTenantId : owner.ownerTenantId();
        return new AdminActor(owner.ownerTenantId(), effectiveTenantId, owner.userId());
    }

    /**
     * 校验当前操作者处于平台默认租户 {@code 0} 且未切换至其他租户观察态，专供 JWK 轮换与提前退役使用。
     *
     * @return 平台管理员操作上下文
     */
    public AdminActor requirePlatformAdmin() {
        AdminActor actor = requireAdminActor();
        if (!SolidConstants.PLATFORM_TENANT_ID.equals(actor.ownerTenantId())
                || !SolidConstants.PLATFORM_TENANT_ID.equals(actor.effectiveTenantId())) {
            throw new BusinessException(ExtSsoServerResultCode.JWK_KEY_PLATFORM_ONLY);
        }
        return actor;
    }

    /**
     * 判断当前系统是否启用 SaaS 多租户模式。
     *
     * @return 开启多租户返回 {@code true}
     */
    public boolean isMultiTenantEnabled() {
        SolidTenantProperties props = tenantPropertiesProvider.getIfAvailable();
        return props != null && props.isEnabled();
    }

    private Long resolveOwnerTenantId() {
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        if (!StringUtils.hasText(rawTenantId)) {
            if (!isMultiTenantEnabled()) {
                return SolidConstants.PLATFORM_TENANT_ID;
            }
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户上下文无效");
        }
        try {
            return Long.parseLong(rawTenantId.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户标识格式无效", ex);
        }
    }

    /**
     * 个人自助访问主体（强绑定真实归属租户与当前用户主键）。
     *
     * @param ownerTenantId 真实归属租户主键
     * @param userId        当前登录用户主键
     */
    public record OwnerActor(Long ownerTenantId, Long userId) {
    }

    /**
     * 管理台访问主体（含真实归属租户与生效工作租户）。
     *
     * @param ownerTenantId     操作者真实归属租户主键
     * @param effectiveTenantId 当前生效工作租户主键
     * @param userId            操作者用户主键
     */
    public record AdminActor(Long ownerTenantId, Long effectiveTenantId, Long userId) {
    }
}
