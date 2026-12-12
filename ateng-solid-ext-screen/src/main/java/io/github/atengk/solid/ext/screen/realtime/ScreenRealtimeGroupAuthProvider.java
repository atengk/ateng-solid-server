package io.github.atengk.solid.ext.screen.realtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.realtime.group.RealtimeGroupAuthProvider;
import io.github.atengk.boot.realtime.session.RealtimeSession;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.screen.entity.ExtScreen;
import io.github.atengk.solid.ext.screen.entity.ExtScreenShare;
import io.github.atengk.solid.ext.screen.enums.ScreenStatusEnum;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenMapper;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenShareMapper;
import io.github.atengk.solid.ext.screen.support.ScreenActiveGroupTracker;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 大屏 WebSocket 订阅群组 Fail-Closed 鉴权提供者。
 * <p>
 * 强制校验群组命名格式 {@code screen:{tenantId}:{screenId}:{published|draft}}，
 * 针对投屏票据（{@code share_ticket}）与管理端票据（{@code ws_ticket}）实施严格的分享归属、状态机、
 * 租户可用性与设计态权限隔离校验。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class ScreenRealtimeGroupAuthProvider implements RealtimeGroupAuthProvider {

    private static final Pattern GROUP_PATTERN = Pattern.compile("^screen:(\\d+):(\\d+):(published|draft)$");
    private static final String AUTH_TYPE_SHARE_TICKET = "share_ticket";
    private static final String AUTH_TYPE_WS_TICKET = "ws_ticket";
    private static final String SHARE_USER_PREFIX = "share:";
    private static final String SHARE_SCOPE_PREFIX = "screen:share:";
    private static final String DESIGN_PERMISSION = "ext:screen:design";

    private final ExtScreenMapper extScreenMapper;
    private final ExtScreenShareMapper extScreenShareMapper;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ScreenActiveGroupTracker activeGroupTracker;
    private final Clock clock;

    @Override
    public boolean canJoin(RealtimeSession session, String groupId) {
        if (session == null || !StringUtils.hasText(groupId)) {
            return false;
        }
        Matcher matcher = GROUP_PATTERN.matcher(groupId.trim());
        if (!matcher.matches()) {
            return false;
        }

        long groupTenantId;
        long screenId;
        try {
            groupTenantId = Long.parseLong(matcher.group(1));
            screenId = Long.parseLong(matcher.group(2));
        } catch (NumberFormatException ex) {
            return false;
        }
        String mode = matcher.group(3);
        String authType = session.getAuthType();

        boolean allowed;
        if (AUTH_TYPE_SHARE_TICKET.equals(authType)) {
            allowed = authorizeShareSession(session, groupTenantId, screenId, mode);
        } else if (AUTH_TYPE_WS_TICKET.equals(authType)) {
            allowed = authorizeAdminSession(session, groupTenantId, screenId, mode);
        } else {
            allowed = false;
        }

        if (allowed) {
            activeGroupTracker.track(groupId.trim());
        }
        return allowed;
    }

    private boolean authorizeShareSession(
            RealtimeSession session,
            long groupTenantId,
            long screenId,
            String mode
    ) {
        if (!"published".equals(mode)) {
            return false;
        }
        if (!Objects.equals(session.getTenantId(), groupTenantId)) {
            return false;
        }
        String userId = session.getUserId();
        if (!StringUtils.hasText(userId) || !userId.startsWith(SHARE_USER_PREFIX)) {
            return false;
        }
        long shareId;
        try {
            shareId = Long.parseLong(userId.substring(SHARE_USER_PREFIX.length()));
        } catch (NumberFormatException ex) {
            return false;
        }
        if (!session.hasScope(SHARE_SCOPE_PREFIX + shareId)) {
            return false;
        }
        if (!isTenantAvailable(groupTenantId)) {
            return false;
        }

        LocalDateTime now = LocalDateTime.now(clock);
        ExtScreenShare share = TenantContextHolder.runWithoutTenant(() -> extScreenShareMapper.selectById(shareId));
        if (share == null
                || !Objects.equals(share.getTenantId() != null ? share.getTenantId() : 0L, groupTenantId)
                || !Objects.equals(share.getScreenId(), screenId)
                || Integer.valueOf(1).equals(share.getRevoked())
                || (share.getExpireTime() != null && !share.getExpireTime().isAfter(now))) {
            return false;
        }

        ExtScreen screen = loadOwnedScreen(groupTenantId, screenId);
        return screen != null
                && ScreenStatusEnum.PUBLISHED.getCode().equals(screen.getStatus())
                && StringUtils.hasText(screen.getPublishedSchemaJson());
    }

    private boolean authorizeAdminSession(
            RealtimeSession session,
            long groupTenantId,
            long screenId,
            String mode
    ) {
        if (!Objects.equals(session.getTenantId(), groupTenantId)) {
            return false;
        }
        if ("draft".equals(mode) && !hasDesignPrivilege(session)) {
            return false;
        }
        if (!isTenantAvailable(groupTenantId)) {
            return false;
        }
        ExtScreen screen = loadOwnedScreen(groupTenantId, screenId);
        if (screen == null) {
            return false;
        }
        if ("published".equals(mode)) {
            return ScreenStatusEnum.PUBLISHED.getCode().equals(screen.getStatus())
                    && StringUtils.hasText(screen.getPublishedSchemaJson());
        }
        return StringUtils.hasText(screen.getDraftSchemaJson());
    }

    private boolean isTenantAvailable(long tenantId) {
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider.getIfAvailable();
        return remoteTenantService == null || remoteTenantService.isTenantAvailable(tenantId);
    }

    private ExtScreen loadOwnedScreen(long tenantId, long screenId) {
        return TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> {
            LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(ExtScreen::getTenantId, tenantId).eq(ExtScreen::getId, screenId);
            return extScreenMapper.selectOne(wrapper);
        });
    }

    private static boolean hasDesignPrivilege(RealtimeSession session) {
        return session.hasPermission(DESIGN_PERMISSION)
                || session.hasPermission("*:*:*")
                || session.hasPermission("*")
                || session.hasRole(SolidConstants.SUPER_ADMIN_ROLE);
    }
}
