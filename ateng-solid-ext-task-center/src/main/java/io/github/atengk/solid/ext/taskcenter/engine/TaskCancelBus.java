package io.github.atengk.solid.ext.taskcenter.engine;

import java.util.function.LongConsumer;

/**
 * 异步任务跨实例实时取消信号总线契约（短标记 + Pub/Sub 广播）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface TaskCancelBus {

    /**
     * 写入任务取消短标记并跨实例广播取消事件。
     *
     * @param taskId 任务主键
     */
    void markAndBroadcastCancel(Long taskId);

    /**
     * 探测跨实例共享取消标记是否已被置位。
     *
     * @param taskId 任务主键
     * @return 已取消返回 {@code true}
     */
    boolean isCancelledMarked(Long taskId);

    /**
     * 注册收到远程取消广播事件后的本机回调。
     *
     * @param listener 任务主键消费回调
     */
    void registerListener(LongConsumer listener);
}
