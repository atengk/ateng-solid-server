package io.github.atengk.solid.auth.service;

import cn.dev33.satoken.stp.StpLogic;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.web.captcha.model.CaptchaResult;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.auth.properties.SolidAuthProperties;
import io.github.atengk.solid.auth.request.AdminLoginRequest;
import io.github.atengk.solid.auth.vo.AdminLoginVO;
import io.github.atengk.solid.auth.vo.AdminProfileVO;
import io.github.atengk.solid.auth.vo.CaptchaVO;
import io.github.atengk.solid.auth.vo.LoginConfigVO;
import io.github.atengk.solid.auth.vo.RouteMenuVO;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.auth.AuthChallengeContext;
import io.github.atengk.solid.common.spi.auth.AuthChallengeDecision;
import io.github.atengk.solid.common.spi.auth.AuthChallengeEvaluator;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.common.spi.auth.AuthPostAuthenticateHook;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.system.api.dto.AdminProfileDTO;
import io.github.atengk.solid.system.api.dto.RouteMenuDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 管理端认证服务：协调验证码前置下发、{@link AuthGrantHandler} 授权路由、{@code satoken-admin} 令牌签发注销及身份路由查询。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Slf4j
@Service
public class AuthService {

    private static final int MAX_EXTRAS_SIZE = 16;
    private static final int MAX_EXTRAS_KEY_LENGTH = 64;
    private static final int MAX_EXTRAS_VALUE_LENGTH = 512;
    private static final Set<String> PRESERVED_EXTRA_KEYS = Set.of("socialBindTicket");
    private static final String SESSION_METADATA_MFA_RECOVERY_CODES = "mfaRecoveryCodes";
    private static final String CHALLENGE_TYPE_MFA = "mfa";

    private final Map<GrantRouteKey, AuthGrantHandler> grantHandlerMap;
    private final List<String> adminGrantTypes;
    private final List<AuthPostAuthenticateHook> postAuthenticateHooks;
    private final List<AuthChallengeEvaluator> challengeEvaluators;
    private final List<AuthPostLogoutHook> postLogoutHooks;
    private final SolidAuthProperties authProperties;
    private final ObjectProvider<CaptchaTemplate> captchaTemplateProvider;
    private final RemoteUserService remoteUserService;
    private final RemotePermissionService remotePermissionService;
    private final TenantResolutionSupport tenantResolutionSupport;
    private final AuthAuditSupport authAuditSupport;
    private final ExtensionCapabilityService extensionCapabilityService;

    /**
     * Spring 装配构造器：通过 {@link ObjectProvider} 安全收集 0..N 个认证后置钩子、二阶段挑战评估器与登出后置钩子。
     *
     * @param grantHandlers               容器中全部授权策略处理器
     * @param authProperties              管理端认证配置属性
     * @param captchaTemplateProvider     图形验证码模板提供者
     * @param remoteUserService           远程用户服务契约
     * @param remotePermissionService     远程权限与路由契约
     * @param tenantResolutionSupport     认证域租户解析协作者
     * @param authAuditSupport            登录审计发布协作者
     * @param extensionCapabilityService  扩展能力探测与裁决协作者
     * @param postAuthenticateHooksProvider 认证后置钩子提供者
     * @param challengeEvaluatorsProvider 二阶段挑战评估器提供者
     * @param postLogoutHooksProvider     登出后置钩子提供者
     */
    @Autowired
    public AuthService(
            List<AuthGrantHandler> grantHandlers,
            SolidAuthProperties authProperties,
            ObjectProvider<CaptchaTemplate> captchaTemplateProvider,
            RemoteUserService remoteUserService,
            RemotePermissionService remotePermissionService,
            TenantResolutionSupport tenantResolutionSupport,
            AuthAuditSupport authAuditSupport,
            ExtensionCapabilityService extensionCapabilityService,
            ObjectProvider<AuthPostAuthenticateHook> postAuthenticateHooksProvider,
            ObjectProvider<AuthChallengeEvaluator> challengeEvaluatorsProvider,
            ObjectProvider<AuthPostLogoutHook> postLogoutHooksProvider
    ) {
        this(
                grantHandlers,
                authProperties,
                captchaTemplateProvider,
                remoteUserService,
                remotePermissionService,
                tenantResolutionSupport,
                authAuditSupport,
                extensionCapabilityService,
                postAuthenticateHooksProvider != null
                        ? postAuthenticateHooksProvider.stream().toList()
                        : Collections.emptyList(),
                challengeEvaluatorsProvider != null
                        ? challengeEvaluatorsProvider.stream().toList()
                        : Collections.emptyList(),
                postLogoutHooksProvider != null
                        ? postLogoutHooksProvider.stream().toList()
                        : Collections.emptyList()
        );
    }

    /**
     * 向后兼容构造器：保留原有 9 参数签名，默认不装配二阶段挑战评估器。
     *
     * @param grantHandlers              容器中全部授权策略处理器
     * @param authProperties             管理端认证配置属性
     * @param captchaTemplateProvider    图形验证码模板提供者
     * @param remoteUserService          远程用户服务契约
     * @param remotePermissionService    远程权限与路由契约
     * @param tenantResolutionSupport    认证域租户解析协作者
     * @param authAuditSupport           登录审计发布协作者
     * @param extensionCapabilityService 扩展能力探测与裁决协作者
     * @param postAuthenticateHooks      认证后置协作钩子集合（可空）
     */
    public AuthService(
            List<AuthGrantHandler> grantHandlers,
            SolidAuthProperties authProperties,
            ObjectProvider<CaptchaTemplate> captchaTemplateProvider,
            RemoteUserService remoteUserService,
            RemotePermissionService remotePermissionService,
            TenantResolutionSupport tenantResolutionSupport,
            AuthAuditSupport authAuditSupport,
            ExtensionCapabilityService extensionCapabilityService,
            List<AuthPostAuthenticateHook> postAuthenticateHooks
    ) {
        this(
                grantHandlers,
                authProperties,
                captchaTemplateProvider,
                remoteUserService,
                remotePermissionService,
                tenantResolutionSupport,
                authAuditSupport,
                extensionCapabilityService,
                postAuthenticateHooks,
                Collections.emptyList()
        );
    }

    /**
     * 向后兼容构造器：保留原有 10 参数签名，默认不装配登出后置钩子。
     *
     * @param grantHandlers              容器中全部授权策略处理器
     * @param authProperties             管理端认证配置属性
     * @param captchaTemplateProvider    图形验证码模板提供者
     * @param remoteUserService          远程用户服务契约
     * @param remotePermissionService    远程权限与路由契约
     * @param tenantResolutionSupport    认证域租户解析协作者
     * @param authAuditSupport           登录审计发布协作者
     * @param extensionCapabilityService 扩展能力探测与裁决协作者
     * @param postAuthenticateHooks      认证后置协作钩子集合（可空）
     * @param challengeEvaluators        二阶段认证挑战评估器集合（可空）
     */
    public AuthService(
            List<AuthGrantHandler> grantHandlers,
            SolidAuthProperties authProperties,
            ObjectProvider<CaptchaTemplate> captchaTemplateProvider,
            RemoteUserService remoteUserService,
            RemotePermissionService remotePermissionService,
            TenantResolutionSupport tenantResolutionSupport,
            AuthAuditSupport authAuditSupport,
            ExtensionCapabilityService extensionCapabilityService,
            List<AuthPostAuthenticateHook> postAuthenticateHooks,
            List<AuthChallengeEvaluator> challengeEvaluators
    ) {
        this(
                grantHandlers,
                authProperties,
                captchaTemplateProvider,
                remoteUserService,
                remotePermissionService,
                tenantResolutionSupport,
                authAuditSupport,
                extensionCapabilityService,
                postAuthenticateHooks,
                challengeEvaluators,
                Collections.emptyList()
        );
    }

    /**
     * 构造认证服务并建立不可变授权策略路由表与按 {@code Ordered} 排好序的钩子/挑战评估器列表。
     *
     * @param grantHandlers              容器中全部授权策略处理器
     * @param authProperties             管理端认证配置属性
     * @param captchaTemplateProvider    图形验证码模板提供者
     * @param remoteUserService          远程用户服务契约
     * @param remotePermissionService    远程权限与路由契约
     * @param tenantResolutionSupport    认证域租户解析协作者
     * @param authAuditSupport           登录审计发布协作者
     * @param extensionCapabilityService 扩展能力探测与裁决协作者
     * @param postAuthenticateHooks      认证后置协作钩子集合（可空）
     * @param challengeEvaluators        二阶段认证挑战评估器集合（可空）
     * @param postLogoutHooks            登出后置协作钩子集合（可空）
     */
    public AuthService(
            List<AuthGrantHandler> grantHandlers,
            SolidAuthProperties authProperties,
            ObjectProvider<CaptchaTemplate> captchaTemplateProvider,
            RemoteUserService remoteUserService,
            RemotePermissionService remotePermissionService,
            TenantResolutionSupport tenantResolutionSupport,
            AuthAuditSupport authAuditSupport,
            ExtensionCapabilityService extensionCapabilityService,
            List<AuthPostAuthenticateHook> postAuthenticateHooks,
            List<AuthChallengeEvaluator> challengeEvaluators,
            List<AuthPostLogoutHook> postLogoutHooks
    ) {
        if (grantHandlers == null || grantHandlers.isEmpty()) {
            this.grantHandlerMap = Collections.emptyMap();
            this.adminGrantTypes = Collections.emptyList();
        } else {
            Map<GrantRouteKey, AuthGrantHandler> handlerMap = new LinkedHashMap<>(grantHandlers.size());
            LinkedHashSet<String> adminTypes = new LinkedHashSet<>();
            for (AuthGrantHandler handler : grantHandlers) {
                if (handler == null || !StringUtils.hasText(handler.getGrantType())) {
                    throw new IllegalStateException("AuthGrantHandler 的 grantType 不能为空");
                }
                if (!StringUtils.hasText(handler.getLoginType())) {
                    throw new IllegalStateException("AuthGrantHandler 的 loginType 不能为空");
                }
                String loginType = handler.getLoginType().trim();
                String grantType = handler.getGrantType().trim();
                GrantRouteKey routeKey = new GrantRouteKey(loginType, grantType);
                AuthGrantHandler previous = handlerMap.putIfAbsent(routeKey, handler);
                if (previous != null) {
                    throw new IllegalStateException(
                            "检测到重复注册的 AuthGrantHandler (loginType=" + loginType + ", grantType=" + grantType + ")"
                    );
                }
                if (SolidConstants.ADMIN_LOGIN_TYPE.equals(loginType) && handler.isPrimaryLoginGrant()) {
                    adminTypes.add(grantType);
                }
            }
            this.grantHandlerMap = Collections.unmodifiableMap(handlerMap);
            this.adminGrantTypes = adminTypes.isEmpty() ? Collections.emptyList() : List.copyOf(adminTypes);
        }
        this.postAuthenticateHooks = sortOrderedList(postAuthenticateHooks);
        this.challengeEvaluators = sortOrderedList(challengeEvaluators);
        this.postLogoutHooks = sortOrderedList(postLogoutHooks);
        this.authProperties = authProperties;
        this.captchaTemplateProvider = captchaTemplateProvider;
        this.remoteUserService = remoteUserService;
        this.remotePermissionService = remotePermissionService;
        this.tenantResolutionSupport = tenantResolutionSupport;
        this.authAuditSupport = authAuditSupport;
        this.extensionCapabilityService = extensionCapabilityService;
    }

    /**
     * 获取管理端登录前置最小能力配置与允许登录前暴露的扩展元数据（不暴露后台非登录扩展）。
     *
     * @return 登录前置能力配置视图对象
     */
    public LoginConfigVO getLoginConfig() {
        boolean tenantEnabled = tenantResolutionSupport.isMultiTenantEnabled();
        boolean captchaEnabled = authProperties != null && authProperties.isCaptchaEnabled();
        return LoginConfigVO.builder()
                .tenantEnabled(tenantEnabled)
                .captchaEnabled(captchaEnabled)
                .enabledGrantTypes(adminGrantTypes)
                .loginExtensions(extensionCapabilityService.listBeforeLoginExtensions())
                .build();
    }

    /**
     * 获取登录前置配置与图形验证码载荷。
     *
     * @return 包含验证码与多租户开启状态的视图对象
     */
    public CaptchaVO getCaptcha() {
        boolean captchaEnabled = authProperties != null && authProperties.isCaptchaEnabled();
        boolean tenantEnabled = tenantResolutionSupport.isMultiTenantEnabled();
        if (!captchaEnabled) {
            return CaptchaVO.builder()
                    .enabled(false)
                    .tenantEnabled(tenantEnabled)
                    .captchaKey("")
                    .imageBase64("")
                    .expireSeconds(0L)
                    .build();
        }
        CaptchaTemplate captchaTemplate = captchaTemplateProvider.getIfAvailable();
        if (captchaTemplate == null) {
            throw new IllegalStateException("已启用登录图形验证码，但容器未装配 CaptchaTemplate");
        }
        CaptchaResult generated = captchaTemplate.generate();
        return CaptchaVO.builder()
                .enabled(true)
                .tenantEnabled(tenantEnabled)
                .captchaKey(generated.captchaKey())
                .imageBase64(generated.imageBase64())
                .expireSeconds(generated.expireSeconds())
                .build();
    }

    /**
     * 执行管理端登录认证、签发 {@code satoken-admin} 会话并发布全链路登录审计事件（向后兼容 4 参重载，默认按未传设备头处理）。
     *
     * @param request        登录请求参数
     * @param tenantIdHeader 可选 {@code X-Tenant-Id} 请求头
     * @param clientIp       客户端来源 IP
     * @param userAgent      客户端原始 User-Agent
     * @return 登录凭据与生效租户摘要
     * @throws BusinessException 请求非法、授权模式不支持或认证前置校验失败时抛出对应业务异常
     */
    public AdminLoginVO login(
            AdminLoginRequest request,
            String tenantIdHeader,
            String clientIp,
            String userAgent
    ) {
        return login(request, tenantIdHeader, null, null, clientIp, userAgent);
    }

    /**
     * 执行管理端登录认证、多设备请求头 Fail-Closed 校验、签发 {@code satoken-admin} 会话并发布全链路登录审计事件。
     *
     * @param request            登录请求参数
     * @param tenantIdHeader     可选 {@code X-Tenant-Id} 请求头
     * @param clientDeviceHeader 可选 {@code X-Client-Device} 请求头（主登录留空归一为 {@code WEB}）
     * @param deviceIdHeader     可选 {@code X-Device-Id} 请求头（{@code DESKTOP} 端必传）
     * @param clientIp           客户端来源 IP
     * @param userAgent          客户端原始 User-Agent
     * @return 登录凭据与生效租户摘要
     * @throws BusinessException 请求非法、设备头校验不通过、授权模式不支持或认证前置校验失败时抛出对应业务异常
     */
    public AdminLoginVO login(
            AdminLoginRequest request,
            String tenantIdHeader,
            String clientDeviceHeader,
            String deviceIdHeader,
            String clientIp,
            String userAgent
    ) {
        if (request == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "登录请求参数不能为空");
        }
        String grantType = StringUtils.hasText(request.getGrantType())
                ? request.getGrantType().trim()
                : SolidConstants.DEFAULT_GRANT_TYPE;
        AuthGrantHandler handler = grantHandlerMap.get(new GrantRouteKey(SolidConstants.ADMIN_LOGIN_TYPE, grantType));
        if (handler == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的认证授权模式: " + grantType);
        }

        ClientDeviceHeaderSupport.ResolvedDeviceContext deviceContext = ClientDeviceHeaderSupport.resolveForLogin(
                clientDeviceHeader,
                deviceIdHeader,
                handler.isPrimaryLoginGrant()
        );
        AuthGrantCommand command = buildGrantCommand(
                request, grantType, tenantIdHeader, deviceContext, clientIp, userAgent
        );

        // 1. 委派对应授权策略核验身份，合并跨阶段恢复参数并按序评估二阶段认证挑战
        AuthenticatedPrincipal principal;
        AuthGrantCommand effectiveCommand = command;
        try {
            principal = handler.authenticate(command);
            if (principal == null) {
                throw new IllegalStateException("AuthGrantHandler 未返回有效的认证主体");
            }
            Map<String, Object> recoveredExtras = handler.resolveRecoveredExtras(command, principal);
            if (!CollectionUtils.isEmpty(recoveredExtras)) {
                effectiveCommand = mergeRecoveredExtras(command, recoveredExtras);
            }
            if (handler.isPrimaryLoginGrant() && !challengeEvaluators.isEmpty()) {
                AuthChallengeContext challengeContext = AuthChallengeContext.builder()
                        .command(command)
                        .grantType(grantType)
                        .primaryLoginGrant(true)
                        .principal(principal)
                        .loginDevice(command.getLoginDevice())
                        .deviceId(command.getDeviceId())
                        .preservedExtras(extractPreservedExtras(command))
                        .build();
                for (AuthChallengeEvaluator evaluator : challengeEvaluators) {
                    AuthChallengeDecision decision = evaluator.evaluate(challengeContext);
                    if (decision != null && decision.isChallengeRequired()) {
                        return buildChallengeLoginVO(principal, decision);
                    }
                }
            }
            for (AuthPostAuthenticateHook hook : postAuthenticateHooks) {
                hook.afterAuthenticate(effectiveCommand, principal);
            }
        } catch (RuntimeException ex) {
            authAuditSupport.publishLoginFailure(command, resolveSafeAuditUsername(handler, command), ex);
            throw ex;
        }

        // 2. 签发 satoken-admin 会话并发布登录成功审计事件
        AdminLoginVO loginVO = issueAdminSession(principal, effectiveCommand, clientIp);
        authAuditSupport.publishLoginSuccess(principal, resolveSafeSuccessMessage(handler, principal), clientIp, userAgent);
        return loginVO;
    }

    /**
     * 注销当前管理端登录会话并发布登出审计事件；遵循多端登出末会话护栏，仅当该账号在 {@code admin} 体系无剩余活跃会话时触发 {@link AuthPostLogoutHook}。
     *
     * @param clientIp  客户端来源 IP
     * @param userAgent 客户端原始 User-Agent
     */
    public void logout(String clientIp, String userAgent) {
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        Long ownerTenantId = AuthContextSupport.parseLongOrNull(
                LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE));
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        String username = loginUser != null ? loginUser.getUserAccount() : null;

        LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE);

        if (userId != null || StringUtils.hasText(username)) {
            authAuditSupport.publishLogoutSuccess(ownerTenantId, userId, username, clientIp, userAgent);
        }
        if (ownerTenantId != null && userId != null
                && AuthContextSupport.hasNoRemainingAdminSessions(ownerTenantId, userId)) {
            notifyPostLogoutHooks(ownerTenantId, userId, AuthLogoutReasons.USER_LOGOUT);
        }
    }

    private void notifyPostLogoutHooks(Long ownerTenantId, Long userId, String reason) {
        for (AuthPostLogoutHook hook : postLogoutHooks) {
            try {
                hook.afterLogout(ownerTenantId, userId, reason);
            } catch (Exception ex) {
                log.warn("主动登出后置钩子执行异常（已隔离不阻断注销）: hook={}, tenantId={}, userId={}, reason={}",
                        hook.getClass().getName(), ownerTenantId, userId, reason, ex);
            }
        }
    }

    /**
     * 获取当前生效租户视角下的登录用户轻量身份摘要与实时角色/权限集合。
     *
     * @return 当前用户身份、权限码与改密提醒标识
     * @throws BusinessException 未登录或目标用户不存在时抛出对应业务异常
     */
    public AdminProfileVO getAdminInfo() {
        Long ownerTenantId = AuthContextSupport.requireOwnerTenantId();
        Long effectiveTenantId = AuthContextSupport.resolveEffectiveTenantId(ownerTenantId);
        Long userId = AuthContextSupport.requireCurrentUserId();

        AdminProfileDTO profile = remoteUserService.getAdminProfile(effectiveTenantId, userId);
        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        List<String> roles = AuthContextSupport.safeDistinctList(stpLogic.getRoleList());
        List<String> permissions = AuthContextSupport.safeDistinctList(stpLogic.getPermissionList());
        boolean tenantEnabled = tenantResolutionSupport.isMultiTenantEnabled();
        List<String> enabledExtensions = extensionCapabilityService.resolveEnabledExtensions(ownerTenantId, tenantEnabled);

        return AdminProfileVO.builder()
                .userId(profile.getUserId())
                .tenantId(profile.getTenantId())
                .tenantName(profile.getTenantName())
                .username(profile.getUsername())
                .nickname(profile.getNickname())
                .avatar(profile.getAvatarUrl())
                .roles(roles)
                .permissions(permissions)
                .enabledExtensions(enabledExtensions)
                .tenantEnabled(tenantEnabled)
                .passwordNeedsChange(profile.getPwdUpdateTime() == null)
                .loginIp(profile.getLoginIp())
                .loginDate(profile.getLoginDate())
                .createTime(profile.getCreateTime())
                .build();
    }

    /**
     * 获取当前生效租户视角下可见的嵌套管理端路由菜单树。
     *
     * @return 动态菜单路由树集合（无可见菜单时返回空集合）
     * @throws BusinessException 未登录或会话上下文非法时抛出 {@code 401}
     */
    public List<RouteMenuVO> getAdminRoutes() {
        Long ownerTenantId = AuthContextSupport.requireOwnerTenantId();
        Long effectiveTenantId = AuthContextSupport.resolveEffectiveTenantId(ownerTenantId);
        Long userId = AuthContextSupport.requireCurrentUserId();
        boolean superAdmin = LoginHelper.isSuperAdmin(SolidConstants.ADMIN_LOGIN_TYPE);
        boolean tenantEnabled = tenantResolutionSupport.isMultiTenantEnabled();

        List<RouteMenuDTO> routeMenus = remotePermissionService.getRouteMenusByUserId(
                ownerTenantId, effectiveTenantId, userId, superAdmin, tenantEnabled
        );
        return toRouteMenuVOList(routeMenus);
    }

    private AuthGrantCommand buildGrantCommand(
            AdminLoginRequest request,
            String grantType,
            String tenantIdHeader,
            ClientDeviceHeaderSupport.ResolvedDeviceContext deviceContext,
            String clientIp,
            String userAgent
    ) {
        Map<String, Object> sanitizedExtras = sanitizeRequestExtras(request.getExtras());
        String normalizedHeaderTenantId = StringUtils.hasText(tenantIdHeader) ? tenantIdHeader.trim() : null;
        return AuthGrantCommand.builder()
                .grantType(grantType)
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .tenantCode(StringUtils.hasText(request.getTenantCode()) ? request.getTenantCode().trim() : null)
                .tenantIdHeader(normalizedHeaderTenantId)
                .username(request.getUsername())
                .password(request.getPassword())
                .captchaKey(request.getCaptchaKey())
                .captchaCode(request.getCaptchaCode())
                .clientIp(clientIp)
                .userAgent(userAgent)
                .loginDevice(deviceContext != null ? deviceContext.loginDevice() : null)
                .deviceId(deviceContext != null ? deviceContext.deviceId() : null)
                .extras(sanitizedExtras)
                .build();
    }

    private static Map<String, Object> sanitizeRequestExtras(Map<String, String> rawExtras) {
        if (CollectionUtils.isEmpty(rawExtras)) {
            return Collections.emptyMap();
        }
        if (rawExtras.size() > MAX_EXTRAS_SIZE) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "扩展参数数量不能超过 16 项");
        }
        Map<String, Object> sanitized = new LinkedHashMap<>(rawExtras.size());
        for (Map.Entry<String, String> entry : rawExtras.entrySet()) {
            String rawKey = entry.getKey();
            if (!StringUtils.hasText(rawKey)) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "扩展参数键名不能为空");
            }
            String trimmedKey = rawKey.trim();
            if (trimmedKey.length() > MAX_EXTRAS_KEY_LENGTH) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "扩展参数键名长度不能超过 64 个字符");
            }
            String value = entry.getValue();
            if (value != null) {
                if (value.length() > MAX_EXTRAS_VALUE_LENGTH) {
                    throw new BusinessException(CommonResultCode.BAD_REQUEST, "扩展参数值长度不能超过 512 个字符");
                }
                sanitized.put(trimmedKey, value);
            }
        }
        return sanitized.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(sanitized);
    }

    private static <T> List<T> sortOrderedList(List<T> items) {
        if (CollectionUtils.isEmpty(items)) {
            return Collections.emptyList();
        }
        List<T> sorted = new ArrayList<>(items.stream()
                .filter(Objects::nonNull)
                .toList());
        if (sorted.isEmpty()) {
            return Collections.emptyList();
        }
        AnnotationAwareOrderComparator.sort(sorted);
        return List.copyOf(sorted);
    }

    private static Map<String, String> extractPreservedExtras(AuthGrantCommand command) {
        if (command == null || CollectionUtils.isEmpty(command.getExtras())) {
            return Collections.emptyMap();
        }
        Map<String, String> preserved = new LinkedHashMap<>();
        for (String key : PRESERVED_EXTRA_KEYS) {
            Object raw = command.getExtras().get(key);
            if (raw instanceof String value && StringUtils.hasText(value) && value.length() <= MAX_EXTRAS_VALUE_LENGTH) {
                preserved.put(key, value);
            }
        }
        return preserved.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(preserved);
    }

    private static AuthGrantCommand mergeRecoveredExtras(AuthGrantCommand baseCommand, Map<String, Object> recoveredExtras) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (!CollectionUtils.isEmpty(baseCommand.getExtras())) {
            merged.putAll(baseCommand.getExtras());
        }
        recoveredExtras.forEach((key, value) -> {
            if (StringUtils.hasText(key) && value != null) {
                merged.putIfAbsent(key, value);
            }
        });
        return AuthGrantCommand.builder()
                .grantType(baseCommand.getGrantType())
                .loginType(baseCommand.getLoginType())
                .tenantCode(baseCommand.getTenantCode())
                .tenantIdHeader(baseCommand.getTenantIdHeader())
                .username(baseCommand.getUsername())
                .password(baseCommand.getPassword())
                .captchaKey(baseCommand.getCaptchaKey())
                .captchaCode(baseCommand.getCaptchaCode())
                .clientIp(baseCommand.getClientIp())
                .userAgent(baseCommand.getUserAgent())
                .loginDevice(baseCommand.getLoginDevice())
                .deviceId(baseCommand.getDeviceId())
                .extras(Collections.unmodifiableMap(merged))
                .build();
    }

    private static AdminLoginVO buildChallengeLoginVO(AuthenticatedPrincipal principal, AuthChallengeDecision decision) {
        String challengeType = decision.getChallengeType();
        boolean mfaChallenge = !StringUtils.hasText(challengeType)
                || CHALLENGE_TYPE_MFA.equalsIgnoreCase(challengeType.trim());
        List<String> methods = CollectionUtils.isEmpty(decision.getAvailableMethods())
                ? Collections.emptyList()
                : List.copyOf(decision.getAvailableMethods());
        return AdminLoginVO.builder()
                .tokenName(null)
                .tokenValue(null)
                .expireIn(0L)
                .tenantId(principal.getTenantId())
                .tenantName(principal.getTenantName())
                .mfaRequired(mfaChallenge)
                .mfaSetupRequired(decision.isSetupRequired())
                .mfaChallengeToken(decision.getChallengeToken())
                .mfaMethods(methods)
                .mfaChallengeExpireSeconds(decision.getExpireSeconds())
                .mfaRecoveryCodes(null)
                .build();
    }

    private static String resolveSafeAuditUsername(AuthGrantHandler handler, AuthGrantCommand command) {
        String auditUsername = handler.resolveAuditUsername(command);
        return StringUtils.hasText(auditUsername) ? auditUsername.trim() : "";
    }

    private static String resolveSafeSuccessMessage(AuthGrantHandler handler, AuthenticatedPrincipal principal) {
        if (principal != null && StringUtils.hasText(principal.getAuditLoginSuccessMessage())) {
            return principal.getAuditLoginSuccessMessage().trim();
        }
        String message = handler.resolveLoginSuccessMessage();
        return StringUtils.hasText(message) ? message.trim() : "登录成功";
    }

    private static List<String> extractMfaRecoveryCodes(Map<String, Object> sessionMetadata) {
        if (CollectionUtils.isEmpty(sessionMetadata)) {
            return null;
        }
        Object rawCodes = sessionMetadata.get(SESSION_METADATA_MFA_RECOVERY_CODES);
        if (!(rawCodes instanceof Collection<?> collection) || collection.isEmpty()) {
            return null;
        }
        List<String> codes = collection.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(StringUtils::hasText)
                .toList();
        return codes.isEmpty() ? null : List.copyOf(codes);
    }

    private AdminLoginVO issueAdminSession(
            AuthenticatedPrincipal principal,
            AuthGrantCommand effectiveCommand,
            String clientIp
    ) {
        LoginUser loginUser = LoginUser.builder()
                .userId(String.valueOf(principal.getUserId()))
                .userAccount(principal.getUsername())
                .userName(principal.getNickname())
                .userType(SolidConstants.ADMIN_LOGIN_TYPE)
                .deptId(principal.getDeptId() != null ? String.valueOf(principal.getDeptId()) : null)
                .tenantId(String.valueOf(principal.getTenantId()))
                .roles(CollectionUtils.isEmpty(principal.getRoles())
                        ? Collections.emptySet()
                        : new LinkedHashSet<>(principal.getRoles()))
                .permissions(Collections.emptySet())
                .build();

        // 优先采纳二阶段挑战恢复的权威设备上下文，否则回落一阶段校验结果并保底 WEB
        String loginDevice = StringUtils.hasText(principal.getLoginDevice())
                ? principal.getLoginDevice().trim()
                : (effectiveCommand != null && StringUtils.hasText(effectiveCommand.getLoginDevice())
                        ? effectiveCommand.getLoginDevice().trim()
                        : SolidConstants.CLIENT_DEVICE_WEB);
        String deviceId = StringUtils.hasText(principal.getDeviceId())
                ? principal.getDeviceId().trim()
                : (effectiveCommand != null && StringUtils.hasText(effectiveCommand.getDeviceId())
                        ? effectiveCommand.getDeviceId().trim()
                        : null);

        SaLoginParameter loginParameter = new SaLoginParameter();
        loginParameter.setDeviceType(loginDevice);
        if (StringUtils.hasText(deviceId)) {
            loginParameter.setDeviceId(deviceId);
        }
        if (SolidConstants.CLIENT_DEVICE_DESKTOP.equals(loginDevice)) {
            long desktopTimeout = authProperties != null
                    ? authProperties.resolveDesktopSessionTimeoutSeconds()
                    : SolidAuthProperties.DEFAULT_DESKTOP_SESSION_TIMEOUT.getSeconds();
            long desktopActiveTimeout = authProperties != null
                    ? authProperties.resolveDesktopSessionActiveTimeoutSeconds()
                    : SolidAuthProperties.DEFAULT_DESKTOP_SESSION_ACTIVE_TIMEOUT.getSeconds();
            loginParameter.setTimeout(desktopTimeout);
            loginParameter.setActiveTimeout(desktopActiveTimeout);
        }
        if (StringUtils.hasText(clientIp)) {
            loginParameter.setTerminalExtra("loginIp", clientIp);
        }
        LoginHelper.login(SolidConstants.ADMIN_LOGIN_TYPE, loginUser, loginParameter);

        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        return AdminLoginVO.builder()
                .tokenName(stpLogic.getTokenName())
                .tokenValue(LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE))
                .expireIn(LoginHelper.getTokenTimeout(SolidConstants.ADMIN_LOGIN_TYPE))
                .tenantId(principal.getTenantId())
                .tenantName(principal.getTenantName())
                .mfaRecoveryCodes(extractMfaRecoveryCodes(principal.getSessionMetadata()))
                .build();
    }

    private static List<RouteMenuVO> toRouteMenuVOList(List<RouteMenuDTO> nodes) {
        if (CollectionUtils.isEmpty(nodes)) {
            return Collections.emptyList();
        }
        return nodes.stream()
                .map(node -> RouteMenuVO.builder()
                        .id(node.getId())
                        .parentId(node.getParentId())
                        .menuType(node.getMenuType())
                        .title(node.getTitle())
                        .name(node.getName())
                        .path(node.getPath())
                        .component(node.getComponent())
                        .redirect(node.getRedirect())
                        .icon(node.getIcon())
                        .sort(node.getSort())
                        .visible(node.getVisible())
                        .keepAlive(node.getKeepAlive())
                        .isExternal(node.getIsExternal())
                        .platformOnly(node.getPlatformOnly())
                        .children(toRouteMenuVOList(node.getChildren()))
                        .build())
                .toList();
    }

    private record GrantRouteKey(String loginType, String grantType) {
    }
}
