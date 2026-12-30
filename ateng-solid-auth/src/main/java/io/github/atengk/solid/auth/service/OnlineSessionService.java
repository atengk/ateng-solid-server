package io.github.atengk.solid.auth.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.satoken.model.OnlineUser;
import io.github.atengk.boot.satoken.model.OnlineUserQuery;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.auth.request.OnlineSessionQuery;
import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.auth.security.OpaqueSessionHandleCodec;
import io.github.atengk.solid.auth.vo.OnlineSessionVO;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 在线会话治理服务：按当前生效租户隔离分页检索在线会话、签密下发不透明操作句柄并执行防自杀与防越权强退。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Slf4j
@Service
public class OnlineSessionService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    private final OpaqueSessionHandleCodec opaqueSessionHandleCodec;
    private final List<AuthPostLogoutHook> postLogoutHooks;

    /**
     * Spring 装配构造器：通过 {@link ObjectProvider} 安全收集 0..N 个登出后置钩子。
     *
     * @param opaqueSessionHandleCodec 不透明会话句柄编解码器
     * @param postLogoutHooksProvider  登出后置钩子提供者
     */
    @Autowired
    public OnlineSessionService(
            OpaqueSessionHandleCodec opaqueSessionHandleCodec,
            ObjectProvider<AuthPostLogoutHook> postLogoutHooksProvider
    ) {
        this(
                opaqueSessionHandleCodec,
                postLogoutHooksProvider != null
                        ? postLogoutHooksProvider.stream().toList()
                        : Collections.emptyList()
        );
    }

    /**
     * 向后兼容构造器：默认不装配登出后置钩子。
     *
     * @param opaqueSessionHandleCodec 不透明会话句柄编解码器
     */
    public OnlineSessionService(OpaqueSessionHandleCodec opaqueSessionHandleCodec) {
        this(opaqueSessionHandleCodec, Collections.emptyList());
    }

    /**
     * 构造在线会话治理服务并按 {@code Ordered} 排序固化登出后置钩子列表。
     *
     * @param opaqueSessionHandleCodec 不透明会话句柄编解码器
     * @param postLogoutHooks          登出后置协作钩子集合（可空）
     */
    public OnlineSessionService(
            OpaqueSessionHandleCodec opaqueSessionHandleCodec,
            List<AuthPostLogoutHook> postLogoutHooks
    ) {
        this.opaqueSessionHandleCodec = opaqueSessionHandleCodec;
        this.postLogoutHooks = sortOrderedHooks(postLogoutHooks);
    }

    /**
     * 分页查询当前生效工作租户下的在线 {@code admin} 会话列表，绝不下发原始访问令牌。
     *
     * @param query 分页与筛选条件
     * @return 在线会话分页结果
     * @throws BusinessException 未登录或无法识别租户上下文时抛出 {@code 401}
     */
    public PageResult<OnlineSessionVO> page(OnlineSessionQuery query) {
        String effectiveTenantId = AuthContextSupport.resolveEffectiveTenantIdString();
        long current = query != null ? query.safeCurrent() : 1L;
        long size = query != null ? Math.min(query.safeSize(), MAX_PAGE_SIZE) : 10L;
        int maxScanLimit = LoginHelper.getOnlineSessionMaxScanLimit();
        if (current > Integer.MAX_VALUE
                || (current - 1L) > Long.MAX_VALUE / size
                || (current - 1L) * size >= maxScanLimit) {
            return PageResult.empty(current, size);
        }

        String normalizedLoginDevice = ClientDeviceHeaderSupport.normalizeOptionalLoginDeviceFilter(
                query != null ? query.getLoginDevice() : null
        );
        String normalizedDeviceId = query != null ? trimToNull(query.getDeviceId()) : null;

        String currentToken = LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE);
        OnlineUserQuery baseQuery = OnlineUserQuery.builder()
                .tenantId(effectiveTenantId)
                .userAccount(query != null ? trimToNull(query.getUsername()) : null)
                .loginIp(query != null ? trimToNull(query.getClientIp()) : null)
                .loginDevice(normalizedLoginDevice)
                .deviceId(normalizedDeviceId)
                .prioritizeTokenValue(currentToken)
                .build();

        PageResult<OnlineUser> rawPage = LoginHelper.searchOnlineUserPage(
                SolidConstants.ADMIN_LOGIN_TYPE,
                baseQuery,
                (int) current,
                (int) size
        );
        if (rawPage == null) {
            return PageResult.empty(current, size);
        }
        if (CollectionUtils.isEmpty(rawPage.getRecords())) {
            return PageResult.of(
                    Collections.emptyList(),
                    rawPage.getTotal(),
                    rawPage.getCurrent(),
                    rawPage.getSize(),
                    rawPage.getPages()
            );
        }

        List<OnlineSessionVO> records = rawPage.getRecords().stream()
                .map(onlineUser -> toOnlineSessionVO(onlineUser, effectiveTenantId, currentToken))
                .toList();

        return PageResult.of(
                records,
                rawPage.getTotal(),
                rawPage.getCurrent(),
                rawPage.getSize(),
                rawPage.getPages()
        );
    }

    /**
     * 校验并解密不透明会话句柄后强退目标在线会话；目标已自然过期时幂等返回成功。
     *
     * @param sessionId 无状态 AES-256-GCM 签密会话句柄
     * @throws BusinessException 句柄无效/跨租户 AAD 不匹配抛出 {@code 400}，强退自身抛出 {@code 101007}，跨租户强退抛出 {@code 403}
     */
    public void kickout(String sessionId) {
        String effectiveTenantId = AuthContextSupport.resolveEffectiveTenantIdString();
        String realToken = opaqueSessionHandleCodec.decode(
                SolidConstants.ADMIN_LOGIN_TYPE,
                effectiveTenantId,
                sessionId
        );
        String currentToken = LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE);
        if (Objects.equals(currentToken, realToken)) {
            throw new BusinessException(AuthResultCode.CANNOT_KICKOUT_SELF);
        }
        // 强退前先反查目标会话真实归属身份，避免踢出后丢失信息或误传操作人身份
        OnlineUser targetSession = postLogoutHooks.isEmpty()
                ? null
                : LoginHelper.getOnlineUserByToken(SolidConstants.ADMIN_LOGIN_TYPE, realToken);
        boolean kicked = LoginHelper.kickoutByTokenForTenant(
                SolidConstants.ADMIN_LOGIN_TYPE, realToken, effectiveTenantId);
        if (kicked && targetSession != null) {
            Long targetTenantId = AuthContextSupport.parseLongOrNull(targetSession.getTenantId());
            Long targetUserId = AuthContextSupport.parseLongOrNull(targetSession.getUserId());
            if (targetTenantId != null && targetUserId != null
                    && AuthContextSupport.hasNoRemainingAdminSessions(targetTenantId, targetUserId)) {
                notifyPostLogoutHooks(targetTenantId, targetUserId, AuthLogoutReasons.ADMIN_KICKOUT);
            }
        }
    }

    /**
     * 查询当前登录用户在其归属租户（{@code ownerTenantId}）下的全部活跃 {@code admin} 会话列表。
     * <p>
     * 强锁定归属租户与本人 {@code userId}，严禁受平台超管跨租户观察态污染；返回的不透明句柄按 {@code ownerTenantId} 签密。
     * </p>
     *
     * @return 本人活跃在线会话列表（当前请求会话优先置顶）
     * @throws BusinessException 未登录或会话上下文失效时抛出 {@code 401}
     */
    public List<OnlineSessionVO> listCurrentUserSessions() {
        Long ownerTenantId = AuthContextSupport.requireOwnerTenantId();
        Long currentUserId = AuthContextSupport.requireCurrentUserId();
        String ownerTenantIdStr = String.valueOf(ownerTenantId);
        String currentToken = LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE);

        OnlineUserQuery query = OnlineUserQuery.builder()
                .tenantId(ownerTenantIdStr)
                .userId(String.valueOf(currentUserId))
                .prioritizeTokenValue(currentToken)
                .build();
        PageResult<OnlineUser> rawPage = LoginHelper.searchOnlineUserPage(
                SolidConstants.ADMIN_LOGIN_TYPE,
                query,
                1,
                MAX_PAGE_SIZE
        );
        if (rawPage == null || CollectionUtils.isEmpty(rawPage.getRecords())) {
            return Collections.emptyList();
        }
        return rawPage.getRecords().stream()
                .map(onlineUser -> toOnlineSessionVO(onlineUser, ownerTenantIdStr, currentToken))
                .toList();
    }

    /**
     * 下线当前登录用户本人名下的指定其他在线 {@code admin} 会话。
     * <p>
     * 强锁定 {@code ownerTenantId} 与本人 {@code userId} 防越权踢他人，禁止自踢当前会话（抛出 {@code 101007}）；
     * 踢出成功后遵循末会话护栏，仅当账号已无剩余活跃会话时触发 {@link AuthPostLogoutHook}。
     * </p>
     *
     * @param sessionId 服务端按 {@code ownerTenantId} 签密的不透明会话句柄
     * @throws BusinessException 句柄无效抛出 {@code 400}，自踢当前会话抛出 {@code 101007}，尝试下线他人会话抛出 {@code 403}
     */
    public void kickoutCurrentUserSession(String sessionId) {
        Long ownerTenantId = AuthContextSupport.requireOwnerTenantId();
        Long currentUserId = AuthContextSupport.requireCurrentUserId();
        String ownerTenantIdStr = String.valueOf(ownerTenantId);
        String currentUserIdStr = String.valueOf(currentUserId);

        // 1. 按归属租户 AAD 解密句柄并阻断自踢当前会话
        String realToken = opaqueSessionHandleCodec.decode(
                SolidConstants.ADMIN_LOGIN_TYPE,
                ownerTenantIdStr,
                sessionId
        );
        String currentToken = LoginHelper.getTokenValue(SolidConstants.ADMIN_LOGIN_TYPE);
        if (Objects.equals(currentToken, realToken)) {
            throw new BusinessException(AuthResultCode.CANNOT_KICKOUT_SELF);
        }

        // 2. 强校验目标会话归属本人租户与本人 userId（目标已自然过期时幂等返回）
        OnlineUser targetSession = LoginHelper.getOnlineUserByToken(SolidConstants.ADMIN_LOGIN_TYPE, realToken);
        if (targetSession == null) {
            return;
        }
        if (!ownerTenantIdStr.equals(targetSession.getTenantId())
                || !currentUserIdStr.equals(targetSession.getUserId())) {
            throw new BusinessException(CommonResultCode.FORBIDDEN, "无权下线他人在线会话");
        }

        // 3. 执行单令牌强退并按末会话护栏决定是否级联触发登出后置钩子
        boolean kicked = LoginHelper.kickoutByTokenForTenant(
                SolidConstants.ADMIN_LOGIN_TYPE,
                realToken,
                ownerTenantIdStr
        );
        if (kicked && AuthContextSupport.hasNoRemainingAdminSessions(ownerTenantId, currentUserId)) {
            notifyPostLogoutHooks(ownerTenantId, currentUserId, AuthLogoutReasons.USER_LOGOUT);
        }
    }

    private void notifyPostLogoutHooks(Long ownerTenantId, Long userId, String reason) {
        for (AuthPostLogoutHook hook : postLogoutHooks) {
            try {
                hook.afterLogout(ownerTenantId, userId, reason);
            } catch (Exception ex) {
                log.warn("在线强退后置钩子执行异常（已隔离不阻断强退）: hook={}, tenantId={}, userId={}, reason={}",
                        hook.getClass().getName(), ownerTenantId, userId, reason, ex);
            }
        }
    }

    private static List<AuthPostLogoutHook> sortOrderedHooks(List<AuthPostLogoutHook> hooks) {
        if (CollectionUtils.isEmpty(hooks)) {
            return Collections.emptyList();
        }
        List<AuthPostLogoutHook> sorted = new ArrayList<>(hooks.stream()
                .filter(Objects::nonNull)
                .toList());
        if (sorted.isEmpty()) {
            return Collections.emptyList();
        }
        AnnotationAwareOrderComparator.sort(sorted);
        return List.copyOf(sorted);
    }

    private OnlineSessionVO toOnlineSessionVO(
            OnlineUser onlineUser,
            String effectiveTenantId,
            String currentToken
    ) {
        String rawToken = onlineUser.getTokenValue();
        String sessionHandle = opaqueSessionHandleCodec.encode(
                SolidConstants.ADMIN_LOGIN_TYPE,
                effectiveTenantId,
                rawToken
        );
        String tokenMask = opaqueSessionHandleCodec.maskToken(rawToken);
        LocalDateTime loginTime = onlineUser.getLoginTime() != null
                ? LocalDateTime.ofInstant(Instant.ofEpochMilli(onlineUser.getLoginTime()), SHANGHAI_ZONE)
                : null;
        long tokenTimeout = onlineUser.getTokenTimeout() != null ? onlineUser.getTokenTimeout() : 0L;

        return OnlineSessionVO.builder()
                .sessionId(sessionHandle)
                .tokenMask(tokenMask)
                .currentSession(Objects.equals(currentToken, rawToken))
                .userId(AuthContextSupport.parseLongOrNull(onlineUser.getUserId()))
                .username(onlineUser.getUserAccount())
                .nickname(onlineUser.getUserName())
                .tenantId(AuthContextSupport.parseLongOrNull(onlineUser.getTenantId()))
                .loginDevice(onlineUser.getLoginDevice())
                .deviceId(onlineUser.getDeviceId())
                .clientIp(onlineUser.getLoginIp())
                .loginTime(loginTime)
                .tokenTimeout(tokenTimeout)
                .build();
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }
}
