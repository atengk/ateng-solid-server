package io.github.atengk.solid.ext.screen.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.screen.entity.ExtScreen;
import io.github.atengk.solid.ext.screen.entity.ExtScreenShare;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;
import io.github.atengk.solid.ext.screen.enums.ScreenStatusEnum;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenMapper;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenShareMapper;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.request.PublicScreenUnlockRequest;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import io.github.atengk.solid.ext.screen.support.ScreenContextSupport;
import io.github.atengk.solid.ext.screen.support.ScreenRealtimeBridge;
import io.github.atengk.solid.ext.screen.support.ScreenSchemaValidator;
import io.github.atengk.solid.ext.screen.support.ScreenShareAccessGrant;
import io.github.atengk.solid.ext.screen.support.ScreenShareStateStore;
import io.github.atengk.solid.ext.screen.vo.PublicScreenMetaVO;
import io.github.atengk.solid.ext.screen.vo.PublicScreenUnlockVO;
import io.github.atengk.solid.ext.screen.vo.ScreenSnapshotVO;
import io.github.atengk.solid.ext.screen.vo.ScreenWidgetMetricResultVO;
import io.github.atengk.solid.ext.screen.vo.ScreenWsTicketVO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * 公开免登录受控投屏两步解锁、只读访问凭证校验、快照轮询与断线换票服务。
 * <p>
 * 全部方法严格忽略外部传入的租户头或大屏参数，仅依据有效 {@code shareToken} 的 SHA-256 哈希反查锁定权威工作租户，
 * 并在校验 {@link RemoteTenantService#isTenantAvailable} 后切换到 {@code runWithTenant} 执行业务读取。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class ScreenPublicService {

    private static final String PUBLIC_WS_PATH = "/public/ext/screen/ws";
    private static final String PUBLIC_ENDPOINT_ID = "screen-public";

    private final ExtScreenShareMapper extScreenShareMapper;
    private final ExtScreenMapper extScreenMapper;
    private final ScreenSchemaValidator schemaValidator;
    private final ScreenMetricQueryService metricQueryService;
    private final ScreenShareStateStore shareStateStore;
    private final SolidExtScreenProperties properties;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<ScreenRealtimeBridge> realtimeBridgeProvider;
    private final Clock clock;

    /**
     * 获取公开投屏前置元数据（解锁前仅返回基础展示信息，严格零画布与零指标泄露）。
     *
     * @param shareToken URL 路径携带的分享明文令牌
     * @return 前置元数据视图
     */
    public PublicScreenMetaVO getMeta(String shareToken) {
        ResolvedShareContext ctx = resolveValidShareAndScreen(shareToken);
        PublicScreenMetaVO vo = new PublicScreenMetaVO();
        vo.setShareName(ctx.share().getShareName());
        vo.setScreenName(ctx.screen().getScreenName());
        vo.setPasscodeRequired(Integer.valueOf(1).equals(ctx.share().getPasscodeRequired()));
        vo.setCanvasWidth(ctx.screen().getCanvasWidth());
        vo.setCanvasHeight(ctx.screen().getCanvasHeight());
        vo.setThemeCode(ctx.screen().getThemeCode());
        return vo;
    }

    /**
     * 执行公开投屏两步解锁的第二步（口令防爆破核验 ➔ 刷新访问时间 ➔ 颁发短效只读访问票据与首连 WS 短票据）。
     *
     * @param shareToken 分享明文令牌
     * @param request    解锁请求（无口令时可为空）
     * @param clientIp   客户端来源 IP（供口令连续错锁计次）
     * @return 解锁响应视图
     */
    public PublicScreenUnlockVO unlock(
            String shareToken,
            PublicScreenUnlockRequest request,
            String clientIp
    ) {
        ResolvedShareContext ctx = resolveValidShareAndScreen(shareToken);
        ExtScreenShare share = ctx.share();
        ExtScreen screen = ctx.screen();
        Long tenantId = ctx.tenantId();

        // 1. 若分享配置了查看口令，严格执行同来源 IP 连续失败锁定守卫与加盐口令核验
        if (Integer.valueOf(1).equals(share.getPasscodeRequired())) {
            if (shareStateStore.isPasscodeLocked(share.getId(), clientIp)) {
                throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_PASSCODE_LOCKED);
            }
            String rawPasscode = request != null ? ScreenContextSupport.trimToNull(request.getPasscode()) : null;
            if (rawPasscode == null || !StringUtils.hasText(share.getPasscodeHash())
                    || !PasswordUtil.matches(rawPasscode, share.getPasscodeHash())) {
                boolean lockedNow = shareStateStore.recordPasscodeFailure(
                        share.getId(),
                        clientIp,
                        properties.getPasscodeMaxAttempts(),
                        properties.getPasscodeLockMinutes()
                );
                throw new BusinessException(
                        lockedNow ? ExtScreenResultCode.SCREEN_SHARE_PASSCODE_LOCKED
                                : ExtScreenResultCode.SCREEN_SHARE_PASSCODE_INVALID
                );
            }
            shareStateStore.clearPasscodeFailures(share.getId(), clientIp);
        }

        // 2. 解锁成功后在锁定租户上下文内刷新最近访问时间
        LocalDateTime now = LocalDateTime.now(clock);
        TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> {
            LambdaUpdateWrapper<ExtScreenShare> updateWrapper = new LambdaUpdateWrapper<>();
            updateWrapper.eq(ExtScreenShare::getId, share.getId())
                    .eq(ExtScreenShare::getTenantId, tenantId)
                    .set(ExtScreenShare::getLastAccessTime, now);
            extScreenShareMapper.update(null, updateWrapper);
        });

        // 3. 颁发受分享剩余有效期封顶的只读访问票据与可选首连 15s WS 短票据
        long accessTtlSeconds = computeAccessTtlSeconds(share, now);
        Integer publishedVersion = screen.getPublishedVersion() != null ? screen.getPublishedVersion() : 1;
        String shareAccessToken = shareStateStore.issueAccessToken(
                share.getId(),
                screen.getId(),
                tenantId,
                publishedVersion,
                Duration.ofSeconds(accessTtlSeconds)
        );

        ScreenRealtimeBridge bridge = realtimeBridgeProvider.getIfAvailable();
        boolean realtimeAvailable = properties.isRealtimeEnabled() && bridge != null;
        String wsTicket = realtimeAvailable
                ? bridge.issueShareWsTicket(share.getId(), tenantId, properties.getWsTicketTtlSeconds())
                : null;

        PublicScreenUnlockVO vo = new PublicScreenUnlockVO();
        vo.setScreenId(screen.getId());
        vo.setScreenName(screen.getScreenName());
        vo.setPublishedVersion(publishedVersion);
        vo.setGroupId(ScreenContextSupport.buildGroupId(tenantId, screen.getId(), "published"));
        vo.setSchema(ctx.publishedSchema());
        vo.setShareAccessToken(shareAccessToken);
        vo.setAccessExpiresInSeconds(accessTtlSeconds);
        vo.setRealtimeEnabled(realtimeAvailable);
        vo.setWsTicket(wsTicket);
        vo.setWsPath(PUBLIC_WS_PATH);
        return vo;
    }

    /**
     * 校验 {@code X-Screen-Share-Token} 并采集已发布大屏全卡最新指标快照（首帧或无 WS 降级轮询消费）。
     *
     * @param shareToken       分享明文令牌
     * @param shareAccessToken 解锁颁发的只读访问凭证
     * @return 整屏指标快照视图
     */
    public ScreenSnapshotVO snapshot(String shareToken, String shareAccessToken) {
        ResolvedShareContext ctx = requireAuthorizedShareContext(shareToken, shareAccessToken);
        List<ScreenWidgetMetricResultVO> items = TenantContextHolder.runWithTenant(
                String.valueOf(ctx.tenantId()),
                () -> metricQueryService.snapshotWidgets(ctx.tenantId(), ctx.publishedSchema().getWidgets())
        );

        ScreenSnapshotVO snapshotVO = new ScreenSnapshotVO();
        snapshotVO.setScreenId(ctx.screen().getId());
        snapshotVO.setMode("published");
        snapshotVO.setVersion(ctx.screen().getPublishedVersion());
        snapshotVO.setSampledAt(DateTimeFormatter.ISO_INSTANT.format(clock.instant()));
        snapshotVO.setItems(items);
        return snapshotVO;
    }

    /**
     * 校验 {@code X-Screen-Share-Token} 并为公开投屏端重新签发 15 秒一次性 WS 短票据（供断线重连换票）。
     *
     * @param shareToken       分享明文令牌
     * @param shareAccessToken 解锁颁发的只读访问凭证
     * @return 新签发的短票据响应视图
     */
    public ScreenWsTicketVO issueWsTicket(String shareToken, String shareAccessToken) {
        ResolvedShareContext ctx = requireAuthorizedShareContext(shareToken, shareAccessToken);
        ScreenRealtimeBridge bridge = realtimeBridgeProvider.getIfAvailable();
        if (!properties.isRealtimeEnabled() || bridge == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_REALTIME_DISABLED);
        }
        int ttlSeconds = properties.getWsTicketTtlSeconds();
        String ticket = bridge.issueShareWsTicket(ctx.share().getId(), ctx.tenantId(), ttlSeconds);
        return new ScreenWsTicketVO(ticket, PUBLIC_WS_PATH, PUBLIC_ENDPOINT_ID, ttlSeconds);
    }

    private ResolvedShareContext requireAuthorizedShareContext(String shareToken, String rawAccessToken) {
        ScreenShareAccessGrant grant = shareStateStore.findAccessGrant(rawAccessToken);
        if (grant == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_ACCESS_TOKEN_INVALID);
        }
        ResolvedShareContext ctx = resolveValidShareAndScreen(shareToken);
        if (!Objects.equals(grant.shareId(), ctx.share().getId())
                || !Objects.equals(grant.screenId(), ctx.screen().getId())
                || !Objects.equals(grant.tenantId(), ctx.tenantId())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_ACCESS_TOKEN_INVALID);
        }
        return ctx;
    }

    private ResolvedShareContext resolveValidShareAndScreen(String rawShareToken) {
        String trimmed = ScreenContextSupport.trimToNull(rawShareToken);
        if (trimmed == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_NOT_FOUND);
        }
        String tokenHash = DigestUtil.sha256Hex(trimmed);
        ExtScreenShare share = TenantContextHolder.runWithoutTenant(() -> {
            LambdaQueryWrapper<ExtScreenShare> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(ExtScreenShare::getTokenHash, tokenHash);
            return extScreenShareMapper.selectOne(wrapper);
        });
        if (share == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_NOT_FOUND);
        }
        if (Integer.valueOf(1).equals(share.getRevoked())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_REVOKED);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (share.getExpireTime() != null && !share.getExpireTime().isAfter(now)) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_EXPIRED);
        }

        long tenantId = share.getTenantId() != null ? share.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider.getIfAvailable();
        if (remoteTenantService != null && !remoteTenantService.isTenantAvailable(tenantId)) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_TENANT_UNAVAILABLE);
        }

        ExtScreen screen = TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> {
            LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(ExtScreen::getTenantId, tenantId)
                    .eq(ExtScreen::getId, share.getScreenId());
            return extScreenMapper.selectOne(wrapper);
        });
        if (screen == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_FOUND);
        }
        if (ScreenStatusEnum.OFFLINE.getCode().equals(screen.getStatus())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_OFFLINE);
        }
        if (!ScreenStatusEnum.PUBLISHED.getCode().equals(screen.getStatus())
                || !StringUtils.hasText(screen.getPublishedSchemaJson())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_PUBLISHED);
        }
        ScreenSchema publishedSchema = schemaValidator.parseStoredNullable(screen.getPublishedSchemaJson());
        if (publishedSchema == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_PUBLISHED);
        }
        return new ResolvedShareContext(share, screen, tenantId, publishedSchema);
    }

    private long computeAccessTtlSeconds(ExtScreenShare share, LocalDateTime now) {
        long maxConfigured = Math.max(60L, properties.getShareAccessTtlSeconds());
        if (share.getExpireTime() == null) {
            return maxConfigured;
        }
        long remaining = Duration.between(now, share.getExpireTime()).getSeconds();
        return Math.max(1L, Math.min(maxConfigured, remaining));
    }

    private record ResolvedShareContext(
            ExtScreenShare share,
            ExtScreen screen,
            Long tenantId,
            ScreenSchema publishedSchema
    ) {
    }
}
