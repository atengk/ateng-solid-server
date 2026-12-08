package io.github.atengk.solid.ext.auth.social.auth.grant;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.ext.auth.social.api.command.TouchSocialLoginCommand;
import io.github.atengk.solid.ext.auth.social.api.dto.SocialBindingDTO;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.ext.auth.social.api.service.RemoteSocialBindingService;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialLoginTicketPayload;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialTicketStore;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 第三方社交直登授权策略处理器（{@code grantType = "social"}）：
 * 原子消费一次性 {@code socialLoginTicket}、校验租户对齐与可用性、通道隔离防爆破锁定、
 * 复核用户启停及实时绑定有效性并 best-effort 刷新展示快照。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
@RequiredArgsConstructor
public class SocialAuthGrantHandler implements AuthGrantHandler {

    /**
     * 社交直登授权模式标识
     */
    public static final String GRANT_TYPE_SOCIAL = "social";

    private static final String EXTRA_TICKET_KEY = "ticket";
    private static final String LOGIN_SUCCESS_MESSAGE = "社交账号登录成功";
    private static final ThreadLocal<String> AUDIT_USERNAME_HOLDER = new ThreadLocal<>();

    private final AuthKernelSupport authKernelSupport;
    private final SocialTicketStore socialTicketStore;
    private final RemoteUserService remoteUserService;
    private final RemotePermissionService remotePermissionService;
    private final ObjectProvider<RemoteSocialBindingService> remoteSocialBindingServiceProvider;

    @Override
    public String getGrantType() {
        return GRANT_TYPE_SOCIAL;
    }

    @Override
    public String resolveLoginSuccessMessage() {
        return LOGIN_SUCCESS_MESSAGE;
    }

    @Override
    public String resolveAuditUsername(AuthGrantCommand command) {
        String captured = AUDIT_USERNAME_HOLDER.get();
        AUDIT_USERNAME_HOLDER.remove();
        if (StringUtils.hasText(captured)) {
            return captured;
        }
        String ticket = command != null ? extractExtraText(command.getExtras(), EXTRA_TICKET_KEY) : null;
        return "social:ticket:" + maskToken(ticket);
    }

    @Override
    public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
        AUDIT_USERNAME_HOLDER.remove();
        // 1. 提取并校验一次性直登票据参数
        String ticket = command != null ? extractExtraText(command.getExtras(), EXTRA_TICKET_KEY) : null;
        if (!StringUtils.hasText(ticket)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "社交直登凭证 ticket 不能为空");
        }

        // 2. 原子读取并销毁 socialLoginTicket（缺失或过期一律 113005）
        SocialLoginTicketPayload payload = socialTicketStore.consumeLoginTicket(ticket.trim());
        if (payload == null
                || payload.getTenantId() == null
                || payload.getUserId() == null
                || !StringUtils.hasText(payload.getProviderKey())
                || !StringUtils.hasText(payload.getExternalUserId())) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID);
        }
        AUDIT_USERNAME_HOLDER.set(buildAuditUsername(payload.getProviderKey(), payload.getExternalUserId()));

        // 3. 复核目标租户可用性与与票据归属一致性（请求携带显式租户但与票据冲突时阻断）
        ResolvedAuthTenant tenant = resolveAndVerifyTenant(command, payload);
        String loginType = StringUtils.hasText(command.getLoginType())
                ? command.getLoginType().trim()
                : SolidConstants.ADMIN_LOGIN_TYPE;

        // 4. 通道隔离防爆破前置锁定检查（与账密锁定键物理隔离）
        String lockAccountKey = buildLockAccountKey(payload.getProviderKey(), payload.getExternalUserId());
        authKernelSupport.assertNotLocked(tenant.tenantId(), loginType, lockAccountKey, command.getClientIp());

        // 5. 复核用户存在性与启停状态
        AdminAuthUserDTO authUser = TenantContextHolder.runWithTenant(
                tenant.tenantId(),
                () -> remoteUserService.getAuthUserById(tenant.tenantId(), payload.getUserId())
        );
        if (authUser == null) {
            authKernelSupport.recordLoginFailureOrThrowLock(
                    tenant.tenantId(), loginType, lockAccountKey, command.getClientIp()
            );
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID);
        }
        if (!CommonStatusEnum.NORMAL.getCode().equals(authUser.getStatus())) {
            throw new BusinessException(SolidConstants.ACCOUNT_DISABLED_CODE, SolidConstants.ACCOUNT_DISABLED_MSG);
        }

        // 6. 二次核验社交绑定在票据窗口内未被个人中心解绑
        RemoteSocialBindingService bindingService = requireRemoteSocialBindingService();
        SocialBindingDTO activeBinding = bindingService.findByIdentity(
                tenant.tenantId(),
                payload.getProviderKey(),
                payload.getExternalScope(),
                payload.getExternalUserId()
        );
        if (activeBinding == null || !Objects.equals(activeBinding.getUserId(), authUser.getUserId())) {
            authKernelSupport.recordLoginFailureOrThrowLock(
                    tenant.tenantId(), loginType, lockAccountKey, command.getClientIp()
            );
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID);
        }

        // 7. 清理通道失败计数、查询角色并 best-effort 刷新展示快照（仅打警告不阻断登录）
        authKernelSupport.clearLoginFailure(tenant.tenantId(), loginType, lockAccountKey);
        List<String> roleKeys = safeList(
                remotePermissionService.getRoleKeysByUserId(tenant.tenantId(), authUser.getUserId())
        );
        touchSnapshotBestEffort(bindingService, activeBinding, payload);

        AUDIT_USERNAME_HOLDER.remove();
        return AuthenticatedPrincipal.builder()
                .userId(authUser.getUserId())
                .tenantId(tenant.tenantId())
                .tenantCode(tenant.tenantCode())
                .tenantName(tenant.tenantName())
                .deptId(authUser.getDeptId())
                .username(authUser.getUsername())
                .nickname(authUser.getNickname())
                .loginType(loginType)
                .roles(roleKeys)
                .permissions(Collections.emptyList())
                .build();
    }

    private ResolvedAuthTenant resolveAndVerifyTenant(AuthGrantCommand command, SocialLoginTicketPayload payload) {
        if (authKernelSupport.isMultiTenantEnabled()
                && (StringUtils.hasText(command.getTenantCode()) || StringUtils.hasText(command.getTenantIdHeader()))) {
            ResolvedAuthTenant explicitTenant = authKernelSupport.resolveAvailableTenant(
                    command.getTenantCode(), command.getTenantIdHeader()
            );
            if (!Objects.equals(explicitTenant.tenantId(), payload.getTenantId())) {
                throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID);
            }
            return explicitTenant;
        }
        ResolvedAuthTenant ticketTenant = authKernelSupport.resolveAvailableTenant(
                payload.getTenantCode(),
                String.valueOf(payload.getTenantId())
        );
        if (!Objects.equals(ticketTenant.tenantId(), payload.getTenantId())) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID);
        }
        return ticketTenant;
    }

    private void touchSnapshotBestEffort(
            RemoteSocialBindingService bindingService,
            SocialBindingDTO activeBinding,
            SocialLoginTicketPayload payload
    ) {
        try {
            bindingService.touchLoginSnapshot(TouchSocialLoginCommand.builder()
                    .tenantId(activeBinding.getTenantId())
                    .bindingId(activeBinding.getId())
                    .externalUsername(payload.getExternalUsername())
                    .externalNickname(payload.getExternalNickname())
                    .externalAvatar(payload.getExternalAvatar())
                    .lastLoginTime(LocalDateTime.now())
                    .build());
        } catch (RuntimeException ex) {
            log.warn("刷新社交登录展示快照失败（已忽略不阻断登录）: bindingId={}, providerKey={}",
                    activeBinding.getId(), payload.getProviderKey(), ex);
        }
    }

    private RemoteSocialBindingService requireRemoteSocialBindingService() {
        RemoteSocialBindingService service = remoteSocialBindingServiceProvider.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED);
        }
        return service;
    }

    static String buildLockAccountKey(String providerKey, String externalUserId) {
        return "social:" + providerKey + ":" + externalUserId;
    }

    static String buildAuditUsername(String providerKey, String externalUserId) {
        return "social:" + providerKey + ":" + maskIdentifier(externalUserId);
    }

    private static String maskIdentifier(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "***";
        }
        String trimmed = raw.trim();
        if (trimmed.length() <= 4) {
            return trimmed.charAt(0) + "***";
        }
        return trimmed.substring(0, 2) + "***" + trimmed.substring(trimmed.length() - 2);
    }

    private static String maskToken(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "none";
        }
        String trimmed = raw.trim();
        if (trimmed.length() <= 8) {
            return "***";
        }
        return trimmed.substring(0, 4) + "***";
    }

    private static String extractExtraText(Map<String, Object> extras, String key) {
        if (CollectionUtils.isEmpty(extras)) {
            return null;
        }
        Object raw = extras.get(key);
        return raw != null ? raw.toString() : null;
    }

    private static List<String> safeList(List<String> values) {
        return CollectionUtils.isEmpty(values) ? Collections.emptyList() : values;
    }
}
