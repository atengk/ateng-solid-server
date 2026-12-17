package io.github.atengk.solid.ext.ai.engine;

import java.time.Duration;

/**
 * 命名 SSE 流式会话短周期归属权存储抽象（支持 Redis 分布式存储与单机内存回退，防越权中止他人流）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface AiStreamOwnershipStore {

    /**
     * 登记流式会话的租户与用户归属快照。
     *
     * @param streamId 流式会话唯一标识
     * @param owner    归属主体信息
     * @param ttl      生存时长（覆盖 SSE 超时窗口）
     */
    void register(String streamId, StreamOwner owner, Duration ttl);

    /**
     * 查询指定流式会话的归属主体；不存在或已过期返回 {@code null}。
     *
     * @param streamId 流式会话唯一标识
     * @return 归属主体快照或 {@code null}
     */
    StreamOwner find(String streamId);

    /**
     * 移除指定流式会话的归属登记。
     *
     * @param streamId 流式会话唯一标识
     */
    void remove(String streamId);

    /**
     * 流式会话归属人身份快照。
     *
     * @param tenantId  所属工作租户主键
     * @param userId    发起流的用户主键
     * @param sessionId 所属个人对话会话主键
     */
    record StreamOwner(Long tenantId, Long userId, Long sessionId) {
    }
}
