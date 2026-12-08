package io.github.atengk.solid.ext.auth.social.auth.hook;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthPostAuthenticateHook;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.ext.auth.social.api.command.BindSocialAccountCommand;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.ext.auth.social.api.service.RemoteSocialBindingService;
import io.github.atengk.solid.ext.auth.social.auth.grant.SocialAuthGrantHandler;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialBindTicketPayload;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialTicketStore;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;

/**
 * 社交首次登录实名核验后置绑定钩子（实现 {@link AuthPostAuthenticateHook}）：
 * <ul>
 *   <li>仅当主授权策略（账密 / OTP 等）核验通过并附带 {@code extras.socialBindTicket} 时触发；</li>
 *   <li>主凭据核验失败时不会进入本钩子，从而安全保留绑定票据供用户重试；</li>
 *   <li>严禁与 {@code grantType = "social"} 链式套娃绑定；进入后原子消费绑定票据防重放，
 *   并在发生跨租户失配（{@code 113005}）、账号抢绑（{@code 113006}）或同渠道重复绑定（{@code 113007}）时原子阻断令牌签发。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class SocialBindPostAuthenticateHook implements AuthPostAuthenticateHook, Ordered {

    /**
     * 登录请求附加绑定票据键名（同步写入操作日志敏感脱敏清单）
     */
    public static final String EXTRA_SOCIAL_BIND_TICKET = "socialBindTicket";

    private static final String LOCK_KEY_PREFIX = "social-bind:";

    private final AuthKernelSupport authKernelSupport;
    private final SocialTicketStore socialTicketStore;
    private final ObjectProvider<RemoteSocialBindingService> remoteSocialBindingServiceProvider;

    @Override
    public int getOrder() {
        return 0;
    }

    @Override
    public void afterAuthenticate(AuthGrantCommand command, AuthenticatedPrincipal principal) {
        if (command == null || principal == null) {
            return;
        }
        String bindTicket = extractExtraText(command.getExtras(), EXTRA_SOCIAL_BIND_TICKET);
        if (!StringUtils.hasText(bindTicket)) {
            return;
        }

        // 1. 严禁社交直登链式再绑定其他第三方账号（且不误吞他人绑定票据）
        if (SocialAuthGrantHandler.GRANT_TYPE_SOCIAL.equalsIgnoreCase(
                command.getGrantType() != null ? command.getGrantType().trim() : ""
        )) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID);
        }

        Long principalTenantId = principal.getTenantId() != null
                ? principal.getTenantId()
                : SolidConstants.PLATFORM_TENANT_ID;
        String loginType = StringUtils.hasText(principal.getLoginType())
                ? principal.getLoginType()
                : SolidConstants.ADMIN_LOGIN_TYPE;
        String lockKey = LOCK_KEY_PREFIX + principal.getUserId();

        // 2. 前置防票据试探锁定检查
        authKernelSupport.assertNotLocked(principalTenantId, loginType, lockKey, command.getClientIp());

        // 3. 原子消费绑定票据（主凭据已通过，进入后无论校验成败一律一次性失效防重放与并发抢绑）
        SocialBindTicketPayload ticketPayload = socialTicketStore.consumeBindTicket(bindTicket.trim());
        if (ticketPayload == null || !Objects.equals(ticketPayload.getTenantId(), principalTenantId)) {
            authKernelSupport.recordLoginFailureOrThrowLock(
                    principalTenantId, loginType, lockKey, command.getClientIp()
            );
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_TICKET_INVALID);
        }

        authKernelSupport.clearLoginFailure(principalTenantId, loginType, lockKey);

        // 4. 原子执行社交身份绑定（同身份刷新放行，抢绑 113006 与同渠道冲突 113007 阻断会话签发）
        RemoteSocialBindingService bindingService = requireRemoteSocialBindingService();
        bindingService.bind(BindSocialAccountCommand.builder()
                .tenantId(principalTenantId)
                .userId(principal.getUserId())
                .providerKey(ticketPayload.getProviderKey())
                .providerType(ticketPayload.getProviderType())
                .externalScope(ticketPayload.getExternalScope())
                .externalUserId(ticketPayload.getExternalUserId())
                .externalUnionId(ticketPayload.getExternalUnionId())
                .externalOpenId(ticketPayload.getExternalOpenId())
                .externalUsername(ticketPayload.getExternalUsername())
                .externalNickname(ticketPayload.getExternalNickname())
                .externalAvatar(ticketPayload.getExternalAvatar())
                .loginTime(LocalDateTime.now())
                .build());
    }

    private RemoteSocialBindingService requireRemoteSocialBindingService() {
        RemoteSocialBindingService service = remoteSocialBindingServiceProvider.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED);
        }
        return service;
    }

    private static String extractExtraText(Map<String, Object> extras, String key) {
        if (CollectionUtils.isEmpty(extras)) {
            return null;
        }
        Object raw = extras.get(key);
        return raw != null ? raw.toString() : null;
    }
}
