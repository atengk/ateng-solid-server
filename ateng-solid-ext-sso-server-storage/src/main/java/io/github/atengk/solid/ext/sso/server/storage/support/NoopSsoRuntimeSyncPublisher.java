package io.github.atengk.solid.ext.sso.server.storage.support;

import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;

import java.util.Collection;

/**
 * 无 Redis 环境下的空操作 {@link SsoRuntimeSyncPublisher} 兜底实现（仅用于离线单测）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class NoopSsoRuntimeSyncPublisher implements SsoRuntimeSyncPublisher {

    @Override
    public void replaceCorsOrigins(Collection<String> origins) {
        // 无 Redis 环境下跳过投影
    }

    @Override
    public void publish(SsoRuntimeSyncEvent event) {
        // 无 Redis 环境下跳过广播
    }
}
