package io.github.atengk.solid.ext.sso.server.storage.support;

import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;

import java.util.Collection;

/**
 * 运行态 Redis CORS 来源投影与 Pub/Sub 热同步广播发布器抽象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface SsoRuntimeSyncPublisher {

    /**
     * 原子替换启用中客户端规范化 {@code allowed_origins} 并集对应的 Redis Set 投影。
     *
     * @param origins 规范化 Origin 集合（为空时清理 Redis 键）
     */
    void replaceCorsOrigins(Collection<String> origins);

    /**
     * 向跨节点统一频道发布热同步事件。
     *
     * @param event 热同步事件载荷
     */
    void publish(SsoRuntimeSyncEvent event);
}
