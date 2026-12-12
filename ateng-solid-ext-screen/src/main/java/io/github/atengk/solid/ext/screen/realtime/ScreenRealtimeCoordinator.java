package io.github.atengk.solid.ext.screen.realtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.realtime.auth.RealtimeHandshakeTicket;
import io.github.atengk.boot.realtime.auth.RealtimeHandshakeTicketService;
import io.github.atengk.boot.realtime.constant.RealtimeCloseStatus;
import io.github.atengk.boot.realtime.model.RealtimeMessage;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.screen.entity.ExtScreen;
import io.github.atengk.solid.ext.screen.entity.ExtScreenShare;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenShareMapper;
import io.github.atengk.solid.ext.screen.support.ScreenActiveGroupTracker;
import io.github.atengk.solid.ext.screen.support.ScreenContextSupport;
import io.github.atengk.solid.ext.screen.support.ScreenLifecycleHook;
import io.github.atengk.solid.ext.screen.support.ScreenRealtimeBridge;
import io.github.atengk.solid.ext.screen.support.ScreenShareStateStore;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 大屏与 {@code ateng-boot-realtime} 底座的实时协同中心，承载 WS 短票据签发、
 * 跨节点分享主体强退（4002）、发布/下线/删除事件广播与在线观众数统计。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class ScreenRealtimeCoordinator implements ScreenRealtimeBridge, ScreenLifecycleHook {

    private static final String ADMIN_ENDPOINT_ID = "default";
    private static final String PUBLIC_ENDPOINT_ID = "screen-public";
    private static final String AUTH_TYPE_WS_TICKET = "ws_ticket";
    private static final String AUTH_TYPE_SHARE_TICKET = "share_ticket";
    private static final String EVENT_SCREEN_PUBLISHED = "screen:published";
    private static final String EVENT_SCREEN_OFFLINE = "screen:offline";
    private static final String SHARE_USER_PREFIX = "share:";
    private static final String SHARE_SCOPE_PREFIX = "screen:share:";

    private final ObjectProvider<RealtimeTemplate> realtimeTemplateProvider;
    private final ObjectProvider<RealtimeHandshakeTicketService> ticketServiceProvider;
    private final ExtScreenShareMapper extScreenShareMapper;
    private final ScreenShareStateStore shareStateStore;
    private final ScreenActiveGroupTracker activeGroupTracker;
    private final Clock clock;

    @Override
    public String issueAdminWsTicket(
            String userId,
            Long tenantId,
            Long originTenantId,
            Set<String> roles,
            Set<String> permissions,
            int ttlSeconds
    ) {
        RealtimeHandshakeTicketService ticketService = ticketServiceProvider.getIfAvailable();
        if (ticketService == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_REALTIME_DISABLED);
        }
        RealtimeHandshakeTicket ticket = RealtimeHandshakeTicket.builder()
                .userId(userId)
                .tenantId(tenantId)
                .originTenantId(originTenantId)
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .authType(AUTH_TYPE_WS_TICKET)
                .endpointId(ADMIN_ENDPOINT_ID)
                .readOnly(true)
                .roles(roles != null ? roles : Collections.emptySet())
                .permissions(permissions != null ? permissions : Collections.emptySet())
                .build();
        return ticketService.issueTicket(ticket, Duration.ofSeconds(Math.max(5, ttlSeconds)));
    }

    @Override
    public String issueShareWsTicket(Long shareId, Long tenantId, int ttlSeconds) {
        RealtimeHandshakeTicketService ticketService = ticketServiceProvider.getIfAvailable();
        if (ticketService == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_REALTIME_DISABLED);
        }
        RealtimeHandshakeTicket ticket = RealtimeHandshakeTicket.builder()
                .userId(SHARE_USER_PREFIX + shareId)
                .tenantId(tenantId)
                .originTenantId(tenantId)
                .authType(AUTH_TYPE_SHARE_TICKET)
                .endpointId(PUBLIC_ENDPOINT_ID)
                .readOnly(true)
                .scopes(Set.of(SHARE_SCOPE_PREFIX + shareId))
                .build();
        return ticketService.issueTicket(ticket, Duration.ofSeconds(Math.max(5, ttlSeconds)));
    }

    @Override
    public void kickoutShare(Long tenantId, Long shareId) {
        RealtimeTemplate template = realtimeTemplateProvider.getIfAvailable();
        if (template == null || shareId == null) {
            return;
        }
        template.kickoutUser(SHARE_USER_PREFIX + shareId, tenantId, RealtimeCloseStatus.USER_KICKED_OUT);
    }

    @Override
    public long countShareOnlineViewers(Long shareId) {
        RealtimeTemplate template = realtimeTemplateProvider.getIfAvailable();
        if (template == null || shareId == null) {
            return 0L;
        }
        return template.getSessionsByUser(SHARE_USER_PREFIX + shareId).size();
    }

    @Override
    public void publishScreenPublished(
            Long tenantId,
            Long screenId,
            Integer publishedVersion,
            LocalDateTime publishedTime
    ) {
        RealtimeTemplate template = realtimeTemplateProvider.getIfAvailable();
        if (template == null || screenId == null) {
            return;
        }
        String groupId = ScreenContextSupport.buildGroupId(tenantId, screenId, "published");
        Map<String, Object> payload = new LinkedHashMap<>(4);
        payload.put("screenId", String.valueOf(screenId));
        payload.put("status", "PUBLISHED");
        payload.put("publishedVersion", publishedVersion);
        payload.put("publishedAt", publishedTime != null
                ? publishedTime.toString()
                : DateTimeFormatter.ISO_INSTANT.format(clock.instant()));

        RealtimeMessage<Map<String, Object>> msg = RealtimeMessage.of(EVENT_SCREEN_PUBLISHED, payload);
        msg.setTenantId(tenantId != null ? String.valueOf(tenantId) : null);
        template.sendToGroup(groupId, msg);
    }

    @Override
    public void publishScreenOffline(Long tenantId, Long screenId) {
        RealtimeTemplate template = realtimeTemplateProvider.getIfAvailable();
        if (template == null || screenId == null) {
            return;
        }
        sendOfflineToGroup(template, tenantId, ScreenContextSupport.buildGroupId(tenantId, screenId, "published"), screenId);
    }

    @Override
    public void dismissScreenGroups(Long tenantId, Long screenId) {
        RealtimeTemplate template = realtimeTemplateProvider.getIfAvailable();
        String pubGroup = ScreenContextSupport.buildGroupId(tenantId, screenId, "published");
        String draftGroup = ScreenContextSupport.buildGroupId(tenantId, screenId, "draft");
        activeGroupTracker.untrack(pubGroup);
        activeGroupTracker.untrack(draftGroup);
        if (template != null) {
            sendOfflineToGroup(template, tenantId, pubGroup, screenId);
            sendOfflineToGroup(template, tenantId, draftGroup, screenId);
            template.dismissGroup(pubGroup);
            template.dismissGroup(draftGroup);
        }
    }

    @Override
    public void onPublished(ExtScreen screen) {
        if (screen == null) {
            return;
        }
        publishScreenPublished(
                screen.getTenantId(),
                screen.getId(),
                screen.getPublishedVersion(),
                screen.getPublishedTime()
        );
    }

    @Override
    public void onOffline(ExtScreen screen) {
        if (screen == null) {
            return;
        }
        long tenantId = screen.getTenantId() != null ? screen.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        List<Long> shareIds = TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> {
            LambdaQueryWrapper<ExtScreenShare> wrapper = new LambdaQueryWrapper<>();
            wrapper.select(ExtScreenShare::getId)
                    .eq(ExtScreenShare::getTenantId, tenantId)
                    .eq(ExtScreenShare::getScreenId, screen.getId());
            return extScreenShareMapper.selectList(wrapper).stream().map(ExtScreenShare::getId).toList();
        });
        if (!CollectionUtils.isEmpty(shareIds)) {
            shareStateStore.evictByShareIds(shareIds);
            for (Long shareId : shareIds) {
                kickoutShare(tenantId, shareId);
            }
        }
        publishScreenOffline(tenantId, screen.getId());
    }

    @Override
    public void onDeleted(ExtScreen screen, List<Long> affectedShareIds) {
        if (screen == null) {
            return;
        }
        long tenantId = screen.getTenantId() != null ? screen.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        if (!CollectionUtils.isEmpty(affectedShareIds)) {
            shareStateStore.evictByShareIds(affectedShareIds);
            for (Long shareId : affectedShareIds) {
                kickoutShare(tenantId, shareId);
            }
        }
        dismissScreenGroups(tenantId, screen.getId());
    }

    @Override
    public long countOnlineViewers(Long tenantId, Long screenId, String mode) {
        RealtimeTemplate template = realtimeTemplateProvider.getIfAvailable();
        if (template == null || screenId == null) {
            return 0L;
        }
        String groupId = ScreenContextSupport.buildGroupId(tenantId, screenId, mode);
        return Math.max(0L, template.getClusterGroupMemberCount(groupId));
    }

    private void sendOfflineToGroup(RealtimeTemplate template, Long tenantId, String groupId, Long screenId) {
        Map<String, Object> payload = new LinkedHashMap<>(3);
        payload.put("screenId", String.valueOf(screenId));
        payload.put("status", "OFFLINE");
        payload.put("offlineAt", DateTimeFormatter.ISO_INSTANT.format(clock.instant()));

        RealtimeMessage<Map<String, Object>> msg = RealtimeMessage.of(EVENT_SCREEN_OFFLINE, payload);
        msg.setTenantId(tenantId != null ? String.valueOf(tenantId) : null);
        template.sendToGroup(groupId, msg);
    }
}
