package io.github.atengk.solid.ext.taskcenter.engine;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongConsumer;

/**
 * 异步任务取消信号总线本地内存实现（单机或无 Redis 离线测试环境使用）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class LocalTaskCancelBus implements TaskCancelBus {

    private static final long MARK_TTL_MS = Duration.ofMinutes(30).toMillis();

    private final ConcurrentHashMap<Long, Long> cancelledMarkers = new ConcurrentHashMap<>();
    private volatile LongConsumer localListener;

    @Override
    public void markAndBroadcastCancel(Long taskId) {
        if (taskId == null) {
            return;
        }
        cancelledMarkers.put(taskId, System.currentTimeMillis() + MARK_TTL_MS);
        LongConsumer consumer = this.localListener;
        if (consumer != null) {
            consumer.accept(taskId);
        }
    }

    @Override
    public boolean isCancelledMarked(Long taskId) {
        if (taskId == null) {
            return false;
        }
        Long expireAt = cancelledMarkers.get(taskId);
        if (expireAt == null) {
            return false;
        }
        if (expireAt < System.currentTimeMillis()) {
            cancelledMarkers.remove(taskId, expireAt);
            return false;
        }
        return true;
    }

    @Override
    public void registerListener(LongConsumer listener) {
        this.localListener = listener;
    }
}
