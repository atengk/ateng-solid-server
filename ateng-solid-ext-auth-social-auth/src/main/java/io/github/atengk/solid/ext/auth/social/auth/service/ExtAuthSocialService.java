package io.github.atengk.solid.ext.auth.social.auth.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.social.exception.SocialAppNotFoundException;
import io.github.atengk.boot.social.exception.SocialException;
import io.github.atengk.boot.social.exception.SocialProviderNotFoundException;
import io.github.atengk.boot.social.exception.SocialRedirectUriInvalidException;
import io.github.atengk.boot.social.exception.SocialSnapshotUserException;
import io.github.atengk.boot.social.exception.SocialStateExpiredException;
import io.github.atengk.boot.social.model.SocialCallback;
import io.github.atengk.boot.social.model.SocialExchangeResult;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.boot.social.model.StateContext;
import io.github.atengk.boot.social.state.SocialStateStore;
import io.github.atengk.boot.social.support.SocialRandomUtil;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.ext.auth.social.api.command.BindSocialAccountCommand;
import io.github.atengk.solid.ext.auth.social.api.dto.SocialBindingDTO;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.ext.auth.social.api.service.RemoteSocialBindingService;
import io.github.atengk.solid.ext.auth.social.auth.model.NormalizedSocialIdentity;
import io.github.atengk.solid.ext.auth.social.auth.properties.SolidExtAuthSocialProperties;
import io.github.atengk.solid.ext.auth.social.auth.request.SocialAuthorizeRequest;
import io.github.atengk.solid.ext.auth.social.auth.request.SocialCallbackRequest;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialBindTicketPayload;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialLoginTicketPayload;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.support.SocialIdentityNormalizer;
import io.github.atengk.solid.ext.auth.social.auth.support.SocialRedirectOriginValidator;
import io.github.atengk.solid.ext.auth.social.auth.vo.SocialAuthorizeVO;
import io.github.atengk.solid.ext.auth.social.auth.vo.SocialCallbackVO;
import io.github.atengk.solid.ext.auth.social.auth.vo.SocialPreviewVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 社交 OAuth2 / OIDC 授权发起与回调四态分流核心编排服务：
 * <ul>
 *   <li>授权阶段校验精准 Origin 白名单与 {@code /auth/social/callback} 路径，结合底座 B50 动态覆写 {@code callbackRedirectUri}；</li>
 *   <li>绑定模式强制锁定 {@code ownerTenantId} 与发起人身份；登录模式锁定目标可用租户；</li>
 *   <li>回调阶段执行防伪 {@code state} 消费、Redis Fail-Closed 异常映射（{@code 113010}）、
 *   7 平台身份归一与 {@code LOGIN_READY / BIND_REQUIRED / BOUND / CANCELLED} 四态收敛。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
@RequiredArgsConstructor
public class ExtAuthSocialService {

    /**
     * 授权意图模式：社交扫码登录
     */
    public static final String MODE_LOGIN = "login";

    /**
     * 授权意图模式：已登录账号个人中心主动绑定
     */
    public static final String MODE_BIND = "bind";

    /**
     * 回调处理结果状态：已绑定，签发直登短效票据
     */
    public static final String STATUS_LOGIN_READY = "LOGIN_READY";

    /**
     * 回调处理结果状态：未绑定，签发实名绑定票据
     */
    public static final String STATUS_BIND_REQUIRED = "BIND_REQUIRED";

    /**
     * 回调处理结果状态：登录态主动绑定完成
     */
    public static final String STATUS_BOUND = "BOUND";

    /**
     * 回调处理结果状态：用户取消或拒绝第三方授权
     */
    public static final String STATUS_CANCELLED = "CANCELLED";

    static final String EXTRA_MODE = "mode";
    static final String EXTRA_TENANT_ID = "tenantId";
    static final String EXTRA_TENANT_CODE = "tenantCode";
    static final String EXTRA_OWNER_TENANT_ID = "ownerTenantId";
    static final String EXTRA_INITIATOR_USER_ID = "initiatorUserId";
    static final String EXTRA_POST_LOGIN_REDIRECT = "postLoginRedirect";

    private final SolidExtAuthSocialProperties socialProperties;
    private final AuthKernelSupport authKernelSupport;
    private final SocialTicketStore socialTicketStore;
    private final SocialIdentityNormalizer socialIdentityNormalizer;
    private final SocialRedirectOriginValidator socialRedirectOriginValidator;
    private final ObjectProvider<SocialAuthTemplate> socialAuthTemplateProvider;
    private final ObjectProvider<SocialStateStore> socialStateStoreProvider;
    private final ObjectProvider<RemoteSocialBindingService> remoteSocialBindingServiceProvider;

    /**
     * 校验渠道、回调 Origin 白名单与当前身份上下文，签发第三方社交授权跳转链接。
     *
     * @param request        授权发起请求参数
     * @param tenantIdHeader 可选 {@code X-Tenant-Id} 请求头（仅 {@code mode=login} 兜底识别）
     * @return 完整第三方授权跳转链接视图
     */
    public SocialAuthorizeVO authorize(SocialAuthorizeRequest request, String tenantIdHeader) {
        if (!socialProperties.isEnabled()) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED);
        }
        if (request == null || !StringUtils.hasText(request.getProviderKey())) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "社交渠道标识不能为空");
        }
        String providerKey = normalizeProviderKey(request.getProviderKey());
        SolidExtAuthSocialProperties.ProviderItem providerItem = socialProperties.findEnabledProvider(providerKey);
        if (providerItem == null) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_PROVIDER_UNAVAILABLE);
        }

        SocialAuthTemplate socialAuthTemplate = requireSocialAuthTemplate();
        String mode = normalizeMode(request.getMode());
        String safePostLoginRedirect = socialRedirectOriginValidator
                .validatePostLoginRedirect(request.getPostLoginRedirect());

        // 1. 校验动态回调地址；未传动态回调地址时确认渠道存在有效静态回调地址，否则按 113003 拦截
        String callbackRedirectUri = null;
        if (StringUtils.hasText(request.getRedirectUri())) {
            callbackRedirectUri = socialRedirectOriginValidator.validateAndNormalizeCallbackUri(
                    request.getRedirectUri(),
                    socialProperties.getAllowedRedirectOrigins()
            );
        } else if (!StringUtils.hasText(providerItem.getRedirectUri())) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }

        // 2. 按模式强绑定归属主体/目标租户，并构建不可篡改防伪 StateContext
        Map<String, Object> extraParams = new LinkedHashMap<>();
        extraParams.put(EXTRA_MODE, mode);
        if (safePostLoginRedirect != null) {
            extraParams.put(EXTRA_POST_LOGIN_REDIRECT, safePostLoginRedirect);
        }

        String lockedTenantId;
        if (MODE_BIND.equals(mode)) {
            AuthenticatedOwner owner = requireAuthenticatedOwner();
            lockedTenantId = String.valueOf(owner.ownerTenantId());
            extraParams.put(EXTRA_OWNER_TENANT_ID, lockedTenantId);
            extraParams.put(EXTRA_INITIATOR_USER_ID, String.valueOf(owner.userId()));
        } else {
            ResolvedAuthTenant tenant = authKernelSupport.resolveAvailableTenant(
                    request.getTenantCode(), tenantIdHeader
            );
            lockedTenantId = String.valueOf(tenant.tenantId());
            extraParams.put(EXTRA_TENANT_ID, lockedTenantId);
            extraParams.put(EXTRA_TENANT_CODE, tenant.tenantCode());
        }

        StateContext stateContext = StateContext.builder()
                .appKey(providerKey)
                .tenantId(lockedTenantId)
                .redirectUrl(safePostLoginRedirect)
                .callbackRedirectUri(callbackRedirectUri)
                .extraParams(extraParams)
                .build();

        // 3. 委派底座生成携带 state、PKCE 与 B50 动态 redirect_uri 的完整授权 URL
        try {
            String authorizeUrl = socialAuthTemplate.getAuthorizeUrl(providerKey, stateContext);
            return SocialAuthorizeVO.builder().authorizeUrl(authorizeUrl).build();
        } catch (RuntimeException ex) {
            throw translateSocialFoundationException(ex, providerKey, "生成授权跳转链接失败");
        }
    }

    /**
     * 处理第三方平台授权回调：校验并消费防伪 {@code state}、完成换码归一并收敛至四态结果。
     *
     * @param request 回调参数载荷
     * @return 四态回调分流视图
     */
    public SocialCallbackVO callback(SocialCallbackRequest request) {
        if (!socialProperties.isEnabled()) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED);
        }
        if (request == null || !StringUtils.hasText(request.getState())) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STATE_INVALID);
        }

        SocialAuthTemplate socialAuthTemplate = requireSocialAuthTemplate();
        SocialStateStore socialStateStore = requireSocialStateStore();
        RemoteSocialBindingService bindingService = requireRemoteSocialBindingService();
        String trimmedState = request.getState().trim();

        // 1. 先预查 state 还原授权签发时的 providerKey 与意图模式，严禁信任前端可控查询参数覆盖
        StateContext preState = readStateFailClosed(socialStateStore, trimmedState);
        if (preState == null || !StringUtils.hasText(preState.getAppKey())) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STATE_INVALID);
        }
        String stateAppKey = normalizeProviderKey(preState.getAppKey());
        if (StringUtils.hasText(request.getProviderKey())
                && !stateAppKey.equals(normalizeProviderKey(request.getProviderKey()))) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STATE_INVALID);
        }
        SolidExtAuthSocialProperties.ProviderItem providerItem = socialProperties.findEnabledProvider(stateAppKey);
        if (providerItem == null) {
            consumeStateQuietly(socialStateStore, trimmedState);
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_PROVIDER_UNAVAILABLE);
        }

        String mode = resolveStateMode(preState);
        String postLoginRedirect = sanitizeStoredPostLoginRedirect(preState);

        // 2. 用户取消或平台返回授权错误时原子消费 state 后直接收敛 CANCELLED 态
        if (StringUtils.hasText(request.getError())) {
            StateContext consumed = consumeStateFailClosed(socialStateStore, trimmedState);
            if (consumed == null) {
                throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STATE_INVALID);
            }
            log.info("第三方社交授权取消或拒绝: providerKey={}, mode={}, error={}",
                    stateAppKey, mode, maskForLog(request.getError()));
            return SocialCallbackVO.builder()
                    .mode(mode)
                    .status(STATUS_CANCELLED)
                    .postLoginRedirect(postLoginRedirect)
                    .message("用户已取消或拒绝第三方授权")
                    .build();
        }

        // 3. 核验有效授权码并经 B50 回放同源 redirect_uri 完成服务端换码与 OIDC 验签
        String effectiveCode = firstNonBlank(request.getCode(), request.getAuthCode());
        if (!StringUtils.hasText(effectiveCode)) {
            consumeStateQuietly(socialStateStore, trimmedState);
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, "缺少第三方平台授权码");
        }

        SocialCallback callback = SocialCallback.builder()
                .state(trimmedState)
                .code(trimToNull(request.getCode()))
                .authCode(trimToNull(request.getAuthCode()))
                .build();

        SocialExchangeResult exchangeResult;
        try {
            exchangeResult = socialAuthTemplate.exchangeUser(stateAppKey, callback);
        } catch (RuntimeException ex) {
            throw translateSocialFoundationException(ex, stateAppKey, "第三方平台换码校验失败");
        }

        if (exchangeResult == null || exchangeResult.getSocialUser() == null) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED);
        }
        SocialUser socialUser = exchangeResult.getSocialUser();
        if (socialUser.isSnapshotUser() && socialProperties.resolveEffectiveRejectSnapshotUser(providerItem)) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_SNAPSHOT_USER_REJECTED);
        }

        // 4. 平台身份归一并构造前端非敏预览快照
        NormalizedSocialIdentity identity = socialIdentityNormalizer.normalize(
                stateAppKey,
                providerItem.resolveNormalizedProviderType(),
                socialUser
        );
        SocialPreviewVO preview = toPreviewVO(identity);
        StateContext effectiveState = exchangeResult.getStateContext() != null
                ? exchangeResult.getStateContext()
                : preState;
        String finalPostLoginRedirect = sanitizeStoredPostLoginRedirect(effectiveState);

        // 5. 按授权意图分流绑定态（BOUND）或登录态（LOGIN_READY / BIND_REQUIRED）
        if (MODE_BIND.equals(mode)) {
            return handleBindModeCallback(effectiveState, identity, preview, finalPostLoginRedirect, bindingService);
        }
        return handleLoginModeCallback(effectiveState, identity, preview, finalPostLoginRedirect, bindingService);
    }

    private SocialCallbackVO handleBindModeCallback(
            StateContext stateContext,
            NormalizedSocialIdentity identity,
            SocialPreviewVO preview,
            String postLoginRedirect,
            RemoteSocialBindingService bindingService
    ) {
        Long expectedOwnerTenantId = parseLongExtra(stateContext, EXTRA_OWNER_TENANT_ID);
        Long expectedInitiatorUserId = parseLongExtra(stateContext, EXTRA_INITIATOR_USER_ID);
        if (expectedOwnerTenantId == null || expectedInitiatorUserId == null) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_BIND_PRINCIPAL_MISMATCH);
        }
        AuthenticatedOwner currentOwner = resolveAuthenticatedOwnerOrNull();
        if (currentOwner == null
                || !Objects.equals(expectedOwnerTenantId, currentOwner.ownerTenantId())
                || !Objects.equals(expectedInitiatorUserId, currentOwner.userId())) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_BIND_PRINCIPAL_MISMATCH);
        }

        bindingService.bind(BindSocialAccountCommand.builder()
                .tenantId(currentOwner.ownerTenantId())
                .userId(currentOwner.userId())
                .providerKey(identity.providerKey())
                .providerType(identity.providerType())
                .externalScope(identity.externalScope())
                .externalUserId(identity.externalUserId())
                .externalUnionId(identity.externalUnionId())
                .externalOpenId(identity.externalOpenId())
                .externalUsername(identity.externalUsername())
                .externalNickname(identity.externalNickname())
                .externalAvatar(identity.externalAvatar())
                .loginTime(LocalDateTime.now())
                .build());

        return SocialCallbackVO.builder()
                .mode(MODE_BIND)
                .status(STATUS_BOUND)
                .postLoginRedirect(postLoginRedirect)
                .socialPreview(preview)
                .message("社交账号绑定成功")
                .build();
    }

    private SocialCallbackVO handleLoginModeCallback(
            StateContext stateContext,
            NormalizedSocialIdentity identity,
            SocialPreviewVO preview,
            String postLoginRedirect,
            RemoteSocialBindingService bindingService
    ) {
        Long tenantId = parseLongExtra(stateContext, EXTRA_TENANT_ID);
        if (tenantId == null && StringUtils.hasText(stateContext.getTenantId())) {
            tenantId = parseLongOrNull(stateContext.getTenantId());
        }
        if (tenantId == null || tenantId < 0L) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STATE_INVALID);
        }
        String tenantCode = trimToNull(extractExtraString(stateContext, EXTRA_TENANT_CODE));
        if (!StringUtils.hasText(tenantCode)) {
            tenantCode = SolidConstants.DEFAULT_TENANT_CODE;
        }

        SocialBindingDTO existingBinding = bindingService.findByIdentity(
                tenantId,
                identity.providerKey(),
                identity.externalScope(),
                identity.externalUserId()
        );

        if (existingBinding != null) {
            int expireSeconds = socialProperties.getLoginTicketExpireSeconds();
            String loginTicket = socialTicketStore.issueLoginTicket(
                    SocialLoginTicketPayload.builder()
                            .tenantId(tenantId)
                            .tenantCode(tenantCode)
                            .userId(existingBinding.getUserId())
                            .providerKey(identity.providerKey())
                            .providerType(identity.providerType())
                            .externalScope(identity.externalScope())
                            .externalUserId(identity.externalUserId())
                            .externalUsername(identity.externalUsername())
                            .externalNickname(identity.externalNickname())
                            .externalAvatar(identity.externalAvatar())
                            .build(),
                    Duration.ofSeconds(expireSeconds)
            );
            return SocialCallbackVO.builder()
                    .mode(MODE_LOGIN)
                    .status(STATUS_LOGIN_READY)
                    .loginTicket(loginTicket)
                    .expireSeconds((long) expireSeconds)
                    .tenantCode(tenantCode)
                    .postLoginRedirect(postLoginRedirect)
                    .socialPreview(preview)
                    .build();
        }

        int expireSeconds = socialProperties.getBindTicketExpireSeconds();
        String bindTicket = socialTicketStore.issueBindTicket(
                SocialBindTicketPayload.builder()
                        .tenantId(tenantId)
                        .tenantCode(tenantCode)
                        .providerKey(identity.providerKey())
                        .providerType(identity.providerType())
                        .externalScope(identity.externalScope())
                        .externalUserId(identity.externalUserId())
                        .externalUnionId(identity.externalUnionId())
                        .externalOpenId(identity.externalOpenId())
                        .externalUsername(identity.externalUsername())
                        .externalNickname(identity.externalNickname())
                        .externalAvatar(identity.externalAvatar())
                        .build(),
                Duration.ofSeconds(expireSeconds)
        );
        return SocialCallbackVO.builder()
                .mode(MODE_LOGIN)
                .status(STATUS_BIND_REQUIRED)
                .bindTicket(bindTicket)
                .expireSeconds((long) expireSeconds)
                .tenantCode(tenantCode)
                .postLoginRedirect(postLoginRedirect)
                .socialPreview(preview)
                .build();
    }

    private SocialAuthTemplate requireSocialAuthTemplate() {
        SocialAuthTemplate template = socialAuthTemplateProvider.getIfAvailable();
        if (template == null) {
            log.error("ext-auth-social 已开启但容器缺失 SocialAuthTemplate，请确认开启 ateng.boot.social.enabled=true");
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED);
        }
        return template;
    }

    private SocialStateStore requireSocialStateStore() {
        SocialStateStore store = socialStateStoreProvider.getIfAvailable();
        if (store == null) {
            log.error("ext-auth-social 已开启但容器缺失 SocialStateStore");
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED);
        }
        return store;
    }

    private RemoteSocialBindingService requireRemoteSocialBindingService() {
        RemoteSocialBindingService service = remoteSocialBindingServiceProvider.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED);
        }
        return service;
    }

    private StateContext readStateFailClosed(SocialStateStore store, String state) {
        try {
            return store.get(state);
        } catch (RuntimeException ex) {
            if (containsDataAccessException(ex)) {
                throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE, ex);
            }
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STATE_INVALID, ex);
        }
    }

    private StateContext consumeStateFailClosed(SocialStateStore store, String state) {
        try {
            return store.consume(state);
        } catch (RuntimeException ex) {
            if (containsDataAccessException(ex)) {
                throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE, ex);
            }
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STATE_INVALID, ex);
        }
    }

    private void consumeStateQuietly(SocialStateStore store, String state) {
        try {
            store.consume(state);
        } catch (RuntimeException ex) {
            if (containsDataAccessException(ex)) {
                throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE, ex);
            }
            log.warn("清理失效社交授权 state 时发生异常: {}", maskForLog(ex.getMessage()));
        }
    }

    private BusinessException translateSocialFoundationException(
            RuntimeException ex,
            String providerKey,
            String summary
    ) {
        if (containsDataAccessException(ex)) {
            return new BusinessException(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE, ex);
        }
        if (ex instanceof SocialStateExpiredException) {
            return new BusinessException(ExtAuthSocialResultCode.SOCIAL_STATE_INVALID, ex);
        }
        if (ex instanceof SocialSnapshotUserException) {
            return new BusinessException(ExtAuthSocialResultCode.SOCIAL_SNAPSHOT_USER_REJECTED, ex);
        }
        if (ex instanceof SocialRedirectUriInvalidException) {
            return new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID, ex);
        }
        if (ex instanceof SocialProviderNotFoundException || ex instanceof SocialAppNotFoundException) {
            return new BusinessException(ExtAuthSocialResultCode.SOCIAL_PROVIDER_UNAVAILABLE, ex);
        }
        if (ex instanceof SocialException) {
            log.warn("{}: providerKey={}, reason={}", summary, providerKey, maskForLog(ex.getMessage()));
            return new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED);
        }
        if (ex instanceof BusinessException be && be.getCode() != null && be.getCode() >= 113000 && be.getCode() < 114000) {
            return be;
        }
        log.warn("{}: providerKey={}, type={}, reason={}",
                summary, providerKey, ex.getClass().getSimpleName(), maskForLog(ex.getMessage()));
        return new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED);
    }

    private AuthenticatedOwner requireAuthenticatedOwner() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "请先登录管理后台后再绑定社交账号");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户身份");
        }
        Long ownerTenantId = resolveOwnerTenantIdFromSession();
        if (ownerTenantId == null) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "当前登录会话缺少有效归属租户");
        }
        return new AuthenticatedOwner(ownerTenantId, userId);
    }

    private AuthenticatedOwner resolveAuthenticatedOwnerOrNull() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            return null;
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        Long ownerTenantId = resolveOwnerTenantIdFromSession();
        if (userId == null || userId <= 0L || ownerTenantId == null) {
            return null;
        }
        return new AuthenticatedOwner(ownerTenantId, userId);
    }

    private Long resolveOwnerTenantIdFromSession() {
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        if (!StringUtils.hasText(rawTenantId)) {
            if (!authKernelSupport.isMultiTenantEnabled()) {
                return SolidConstants.PLATFORM_TENANT_ID;
            }
            return null;
        }
        return parseLongOrNull(rawTenantId);
    }

    private String sanitizeStoredPostLoginRedirect(StateContext context) {
        String raw = context != null
                ? firstNonBlank(extractExtraString(context, EXTRA_POST_LOGIN_REDIRECT), context.getRedirectUrl())
                : null;
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return socialRedirectOriginValidator.validatePostLoginRedirect(raw);
        } catch (BusinessException ex) {
            return null;
        }
    }

    private static String resolveStateMode(StateContext context) {
        String raw = extractExtraString(context, EXTRA_MODE);
        return MODE_BIND.equalsIgnoreCase(raw) ? MODE_BIND : MODE_LOGIN;
    }

    private static String normalizeMode(String rawMode) {
        if (!StringUtils.hasText(rawMode)) {
            return MODE_LOGIN;
        }
        String normalized = rawMode.trim().toLowerCase(Locale.ROOT);
        if (MODE_LOGIN.equals(normalized) || MODE_BIND.equals(normalized)) {
            return normalized;
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的社交授权模式: " + rawMode);
    }

    private static String normalizeProviderKey(String providerKey) {
        return providerKey.trim().toLowerCase(Locale.ROOT);
    }

    private static String extractExtraString(StateContext context, String key) {
        if (context == null || context.getExtraParams() == null) {
            return null;
        }
        Object value = context.getExtraParams().get(key);
        return value != null ? value.toString() : null;
    }

    private static Long parseLongExtra(StateContext context, String key) {
        return parseLongOrNull(extractExtraString(context, key));
    }

    private static Long parseLongOrNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            return parsed >= 0L ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean containsDataAccessException(Throwable throwable) {
        Set<Throwable> visited = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        Throwable cursor = throwable;
        while (cursor != null && visited.add(cursor)) {
            if (cursor instanceof DataAccessException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static SocialPreviewVO toPreviewVO(NormalizedSocialIdentity identity) {
        return SocialPreviewVO.builder()
                .providerKey(identity.providerKey())
                .providerType(identity.providerType())
                .nickname(identity.externalNickname())
                .avatar(identity.externalAvatar())
                .username(identity.externalUsername())
                .build();
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static String firstNonBlank(String... candidates) {
        if (candidates == null) {
            return null;
        }
        for (String candidate : candidates) {
            if (StringUtils.hasText(candidate)) {
                return candidate.trim();
            }
        }
        return null;
    }

    private static String maskForLog(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        return SocialRandomUtil.maskSensitive(raw);
    }

    private record AuthenticatedOwner(Long ownerTenantId, Long userId) {
    }
}
