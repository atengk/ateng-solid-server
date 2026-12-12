package io.github.atengk.solid.ext.screen.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.screen.entity.ExtScreen;
import io.github.atengk.solid.ext.screen.entity.ExtScreenShare;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;
import io.github.atengk.solid.ext.screen.enums.ScreenStatusEnum;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenMapper;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenShareMapper;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.request.ScreenShareCreateRequest;
import io.github.atengk.solid.ext.screen.request.ScreenWsTicketRequest;
import io.github.atengk.solid.ext.screen.support.ScreenContextSupport;
import io.github.atengk.solid.ext.screen.support.ScreenRealtimeBridge;
import io.github.atengk.solid.ext.screen.support.ScreenShareStateStore;
import io.github.atengk.solid.ext.screen.vo.ScreenShareCreatedVO;
import io.github.atengk.solid.ext.screen.vo.ScreenShareVO;
import io.github.atengk.solid.ext.screen.vo.ScreenWsTicketVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 大屏免登录受控投屏分享治理与管理端 WebSocket 短票据签发服务。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class ScreenShareManageService {

    private static final String SHARE_TOKEN_PREFIX = "scr_";
    private static final String ADMIN_WS_PATH = "/admin/ext/screen/ws";
    private static final String ADMIN_ENDPOINT_ID = "default";
    private static final String PUBLIC_SHARE_PATH_PREFIX = "/screen/share/";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ExtScreenMapper extScreenMapper;
    private final ExtScreenShareMapper extScreenShareMapper;
    private final ScreenShareStateStore shareStateStore;
    private final SolidExtScreenProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<ScreenRealtimeBridge> realtimeBridgeProvider;
    private final Clock clock;

    /**
     * 列出当前租户下指定大屏关联的全部投屏分享（永久脱敏，绝不返还明文令牌）。
     *
     * @param screenId 大屏主键
     * @return 脱敏分享视图列表（永不为 {@code null}）
     */
    public List<ScreenShareVO> listShares(Long screenId) {
        Long tenantId = requireEffectiveTenantId();
        requireOwnedScreen(tenantId, screenId);

        LambdaQueryWrapper<ExtScreenShare> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtScreenShare::getTenantId, tenantId)
                .eq(ExtScreenShare::getScreenId, screenId)
                .orderByDesc(ExtScreenShare::getCreateTime)
                .orderByDesc(ExtScreenShare::getId);
        List<ExtScreenShare> shares = extScreenShareMapper.selectList(wrapper);
        if (CollectionUtils.isEmpty(shares)) {
            return Collections.emptyList();
        }
        ScreenRealtimeBridge bridge = realtimeBridgeProvider.getIfAvailable();
        return shares.stream()
                .map(share -> toShareVO(share, bridge != null ? bridge.countShareOnlineViewers(share.getId()) : 0L))
                .toList();
    }

    /**
     * 为已发布大屏创建一条新的免登录受控投屏分享（仅此一次返回明文 {@code shareToken} 与拼装路径）。
     *
     * @param screenId 大屏主键
     * @param request  创建参数
     * @return 含一次性明文链接的分享创建响应视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ScreenShareCreatedVO createShare(Long screenId, ScreenShareCreateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen screen = requireOwnedScreen(tenantId, screenId);
        if (ScreenStatusEnum.OFFLINE.getCode().equals(screen.getStatus())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_OFFLINE, "已下线大屏禁止新建公开分享");
        }
        if (!ScreenStatusEnum.PUBLISHED.getCode().equals(screen.getStatus())
                || !StringUtils.hasText(screen.getPublishedSchemaJson())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_PUBLISHED, "请先发布大屏再创建公开分享");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        if (request.getExpireTime() != null && !request.getExpireTime().isAfter(now)) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "分享有效期必须晚于当前时间");
        }

        // 1. 强控单屏未撤销且未过期活跃分享数量上限（默认 20）
        long activeCount = countActiveShares(tenantId, screenId, now);
        if (activeCount >= properties.getMaxSharesPerScreen()) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_LIMIT_EXCEEDED);
        }

        // 2. 生成高熵 scr_ 令牌并仅持久化 SHA-256 单向摘要与前缀，口令采用加盐哈希
        String rawShareToken = generateShareToken();
        String tokenHash = DigestUtil.sha256Hex(rawShareToken);
        String tokenPrefix = rawShareToken.substring(0, Math.min(8, rawShareToken.length())) + "****";

        String rawPasscode = ScreenContextSupport.trimToNull(request.getPasscode());
        boolean passcodeRequired = rawPasscode != null;

        ExtScreenShare share = new ExtScreenShare();
        share.setTenantId(tenantId);
        share.setScreenId(screenId);
        share.setShareName(request.getShareName().trim());
        share.setTokenHash(tokenHash);
        share.setTokenPrefix(tokenPrefix);
        share.setPasscodeRequired(passcodeRequired ? 1 : 0);
        share.setPasscodeHash(passcodeRequired ? PasswordUtil.hash(rawPasscode) : null);
        share.setExpireTime(request.getExpireTime());
        share.setRevoked(0);

        extScreenShareMapper.insert(share);

        ScreenShareCreatedVO createdVO = new ScreenShareCreatedVO();
        copyBaseFields(share, 0L, createdVO);
        createdVO.setShareToken(rawShareToken);
        createdVO.setSharePath(PUBLIC_SHARE_PATH_PREFIX + rawShareToken);
        return createdVO;
    }

    /**
     * 手动撤销指定分享，并在事务提交后即时驱逐只读凭证且踢断全节点关联在线投屏会话。
     *
     * @param shareId 分享主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeShare(Long shareId) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreenShare share = requireOwnedShare(tenantId, shareId);
        if (!Integer.valueOf(1).equals(share.getRevoked())) {
            share.setRevoked(1);
            extScreenShareMapper.updateById(share);
        }
        runAfterCommit(() -> evictAndKickShare(tenantId, shareId));
    }

    /**
     * 逻辑删除指定分享，并在事务提交后即时驱逐只读凭证且踢断全节点关联在线投屏会话。
     *
     * @param shareId 分享主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteShare(Long shareId) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreenShare share = requireOwnedShare(tenantId, shareId);
        extScreenShareMapper.deleteById(share);
        runAfterCommit(() -> evictAndKickShare(tenantId, shareId));
    }

    /**
     * 基于当前登录后台主体与工作租户签发 15 秒一次性管理端 WebSocket 握手短票据。
     *
     * @param userId         当前登录用户主键字符串
     * @param originTenantId 原始登录归属租户主键
     * @param roles          角色编码集合
     * @param permissions    权限码集合
     * @param request        可选目标大屏与模式参数
     * @return 一次性短票据响应视图
     */
    public ScreenWsTicketVO issueAdminWsTicket(
            String userId,
            Long originTenantId,
            Set<String> roles,
            Set<String> permissions,
            ScreenWsTicketRequest request
    ) {
        ScreenRealtimeBridge bridge = realtimeBridgeProvider.getIfAvailable();
        if (!properties.isRealtimeEnabled() || bridge == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_REALTIME_DISABLED);
        }
        Long effectiveTenantId = requireEffectiveTenantId();
        if (request != null && request.getScreenId() != null) {
            requireOwnedScreen(effectiveTenantId, request.getScreenId());
        }
        int ttlSeconds = properties.getWsTicketTtlSeconds();
        String ticket = bridge.issueAdminWsTicket(
                userId,
                effectiveTenantId,
                originTenantId != null ? originTenantId : effectiveTenantId,
                roles,
                permissions,
                ttlSeconds
        );
        return new ScreenWsTicketVO(ticket, ADMIN_WS_PATH, ADMIN_ENDPOINT_ID, ttlSeconds);
    }

    private void evictAndKickShare(Long tenantId, Long shareId) {
        shareStateStore.evictByShareIds(List.of(shareId));
        ScreenRealtimeBridge bridge = realtimeBridgeProvider.getIfAvailable();
        if (bridge != null) {
            bridge.kickoutShare(tenantId, shareId);
        }
    }

    private long countActiveShares(Long tenantId, Long screenId, LocalDateTime now) {
        LambdaQueryWrapper<ExtScreenShare> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtScreenShare::getTenantId, tenantId)
                .eq(ExtScreenShare::getScreenId, screenId)
                .eq(ExtScreenShare::getRevoked, 0)
                .and(q -> q.isNull(ExtScreenShare::getExpireTime).or().gt(ExtScreenShare::getExpireTime, now));
        return extScreenShareMapper.selectCount(wrapper);
    }

    private ExtScreen requireOwnedScreen(Long tenantId, Long screenId) {
        if (screenId == null || screenId <= 0) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_FOUND);
        }
        LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtScreen::getTenantId, tenantId).eq(ExtScreen::getId, screenId);
        ExtScreen entity = extScreenMapper.selectOne(wrapper);
        if (entity == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_FOUND);
        }
        return entity;
    }

    private ExtScreenShare requireOwnedShare(Long tenantId, Long shareId) {
        if (shareId == null || shareId <= 0) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_NOT_FOUND);
        }
        LambdaQueryWrapper<ExtScreenShare> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtScreenShare::getTenantId, tenantId).eq(ExtScreenShare::getId, shareId);
        ExtScreenShare share = extScreenShareMapper.selectOne(wrapper);
        if (share == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SHARE_NOT_FOUND);
        }
        return share;
    }

    private Long requireEffectiveTenantId() {
        return ScreenContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private static void runAfterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private static String generateShareToken() {
        byte[] bytes = new byte[24];
        SECURE_RANDOM.nextBytes(bytes);
        return SHARE_TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static ScreenShareVO toShareVO(ExtScreenShare share, long onlineCount) {
        ScreenShareVO vo = new ScreenShareVO();
        copyBaseFields(share, onlineCount, vo);
        return vo;
    }

    private static void copyBaseFields(ExtScreenShare share, long onlineCount, ScreenShareVO target) {
        target.setId(share.getId());
        target.setScreenId(share.getScreenId());
        target.setShareName(share.getShareName());
        target.setTokenPrefix(share.getTokenPrefix());
        target.setPasscodeRequired(Integer.valueOf(1).equals(share.getPasscodeRequired()));
        target.setExpireTime(share.getExpireTime());
        target.setRevoked(Integer.valueOf(1).equals(share.getRevoked()));
        target.setLastAccessTime(share.getLastAccessTime());
        target.setOnlineCount(onlineCount);
        target.setCreateTime(share.getCreateTime());
    }
}
