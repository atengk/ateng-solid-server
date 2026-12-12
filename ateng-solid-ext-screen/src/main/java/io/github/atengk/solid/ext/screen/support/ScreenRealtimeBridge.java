package io.github.atengk.solid.ext.screen.support;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 大屏与可选实时通信基础设施间的解耦桥接契约，屏蔽 {@code ateng-boot-realtime} 可选依赖。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface ScreenRealtimeBridge {

    /**
     * 为管理端运行态签发绑定 {@code endpointId=default} 的一次性 {@code rtkt_} 握手短票据。
     *
     * @param userId         用户标识
     * @param tenantId       权威工作租户主键
     * @param originTenantId 原始登录归属租户主键
     * @param roles          角色集合
     * @param permissions    权限码集合
     * @param ttlSeconds     票据有效期秒数
     * @return 一次性短票据字符串
     */
    String issueAdminWsTicket(
            String userId,
            Long tenantId,
            Long originTenantId,
            Set<String> roles,
            Set<String> permissions,
            int ttlSeconds
    );

    /**
     * 为公开投屏端签发绑定 {@code endpointId=screen-public} 与 {@code share:{shareId}} 主体的一次性短票据。
     *
     * @param shareId    投屏分享主键
     * @param tenantId   锁定工作租户主键
     * @param ttlSeconds 票据有效期秒数
     * @return 一次性短票据字符串
     */
    String issueShareWsTicket(Long shareId, Long tenantId, int ttlSeconds);

    /**
     * 跨集群踢断指定分享逻辑主体（{@code share:{shareId}}）的全部在线投屏长连接（关闭码 4002）。
     *
     * @param tenantId 归属租户主键
     * @param shareId  投屏分享主键
     */
    void kickoutShare(Long tenantId, Long shareId);

    /**
     * 统计指定分享逻辑主体的在线连接数。
     *
     * @param shareId 投屏分享主键
     * @return 在线连接数
     */
    long countShareOnlineViewers(Long shareId);

    /**
     * 向指定大屏已发布群组广播大屏重新发布事件（非可丢弃消息）。
     *
     * @param tenantId         租户主键
     * @param screenId         大屏主键
     * @param publishedVersion 最新已发布版本号
     * @param publishedTime    发布时间
     */
    void publishScreenPublished(
            Long tenantId,
            Long screenId,
            Integer publishedVersion,
            LocalDateTime publishedTime
    );

    /**
     * 向指定大屏群组广播大屏下线通知并清理在线会话。
     *
     * @param tenantId 租户主键
     * @param screenId 大屏主键
     */
    void publishScreenOffline(Long tenantId, Long screenId);

    /**
     * 解散指定大屏名下所有运行态订阅群组（已发布与草稿态）。
     *
     * @param tenantId 租户主键
     * @param screenId 大屏主键
     */
    void dismissScreenGroups(Long tenantId, Long screenId);
}
