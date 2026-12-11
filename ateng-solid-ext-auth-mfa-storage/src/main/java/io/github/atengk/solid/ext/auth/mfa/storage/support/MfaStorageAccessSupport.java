package io.github.atengk.solid.ext.auth.mfa.storage.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * {@code ext-auth-mfa-storage} 访问主体与上下文解析支撑。
 * <p>
 * 个人中心端点强制锁定当前管理端登录主体的真实归属租户（{@code ownerTenantId}），
 * 严禁受平台超管跨租户观察态切换头影响；管理台端点按生效工作租户隔离操作。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class MfaStorageAccessSupport {

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;

    /**
     * 解析并校验当前登录管理端主体及其真实归属租户（免疫超管跨租户观察态）。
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
        Long ownerTenantId = resolveOwnerTenantId();
        return new OwnerActor(ownerTenantId, userId);
    }

    /**
     * 解析当前管理台操作主体的归属租户与当前生效工作租户。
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
     * 判断当前系统是否开启 SaaS 多租户业务模式。
     *
     * @return 开启多租户返回 {@code true}
     */
    public boolean isMultiTenantEnabled() {
        SolidTenantProperties props = tenantPropertiesProvider.getIfAvailable();
        return props != null && props.isEnabled();
    }

    /**
     * 组装 {@code MfaTemplate} 使用的同时间步防重放主体键（格式 {@code tenantId:userId}）。
     *
     * @param tenantId 租户主键
     * @param userId   用户主键
     * @return 非空防重放主体键
     */
    public static String replaySubjectKey(Long tenantId, Long userId) {
        long safeTenantId = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        return safeTenantId + ":" + userId;
    }

    /**
     * 根据单/多租户模式格式化 {@code otpauth://totp/} 账户标签。
     * <p>
     * 单租户模式固定返回 {@code username}；多租户模式格式化为 {@code username@tenantCode}，
     * 避免跨租户同名账号在认证器中互相覆盖。
     * </p>
     *
     * @param username 登录账号
     * @param tenantId 所属租户主键
     * @return 格式化后的认证器账户标签
     */
    public String formatTotpAccount(String username, Long tenantId) {
        if (!StringUtils.hasText(username)) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_TARGET_USER_NOT_FOUND);
        }
        String normalizedUsername = username.trim();
        if (!isMultiTenantEnabled()) {
            return normalizedUsername;
        }
        long safeTenantId = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider.getIfAvailable();
        TenantAuthDTO tenant = remoteTenantService != null ? remoteTenantService.getTenantById(safeTenantId) : null;
        String suffix = (tenant != null && StringUtils.hasText(tenant.getTenantCode()))
                ? tenant.getTenantCode().trim()
                : String.valueOf(safeTenantId);
        return normalizedUsername + "@" + suffix;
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
     * 个人中心访问主体（锁定真实归属租户与当前登录用户主键）。
     *
     * @param ownerTenantId 真实归属租户主键
     * @param userId        当前登录用户主键
     */
    public record OwnerActor(Long ownerTenantId, Long userId) {
    }

    /**
     * 管理台访问主体（包含归属租户与工作生效租户）。
     *
     * @param ownerTenantId     操作者真实归属租户主键
     * @param effectiveTenantId 当前请求生效工作租户主键
     * @param userId            操作者用户主键
     */
    public record AdminActor(Long ownerTenantId, Long effectiveTenantId, Long userId) {
    }
}
