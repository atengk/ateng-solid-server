package io.github.atengk.solid.ext.taskcenter.engine;

import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 异步任务取消协同器，统一联动本机运行句柄中断、本地原子位与跨实例 Redis 短标记/PubSub 广播。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
public class TaskCancelCoordinator {

    private static final long REMOTE_PROBE_INTERVAL_MS = 500L;

    private final TaskCancelBus cancelBus;
    private final ConcurrentHashMap<Long, RunningHandle> runningHandles = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, AtomicBoolean> localCancelledSignals = new ConcurrentHashMap<>();

    /**
     * 构造取消协同器并向底层总线挂载本机唤醒监听器。
     *
     * @param cancelBus 取消信号总线（Redis 或本地实现）
     */
    public TaskCancelCoordinator(TaskCancelBus cancelBus) {
        this.cancelBus = cancelBus;
        this.cancelBus.registerListener(this::handleRemoteCancelSignal);
    }

    /**
     * 登记本节点正在运行的任务线程句柄（在开跑进入受管上下文后调用）。
     *
     * @param taskId           任务主键
     * @param runningFuture    受管虚拟线程 Future 句柄
     * @param localCancelFlag  上下文持有的本地取消标记位
     */
    public void registerRunning(Long taskId, Future<?> runningFuture, AtomicBoolean localCancelFlag) {
        if (taskId == null) {
            return;
        }
        AtomicBoolean cancelledBeforeStart = localCancelledSignals.get(taskId);
        if (cancelledBeforeStart != null && cancelledBeforeStart.get() && localCancelFlag != null) {
            localCancelFlag.set(true);
        }
        runningHandles.put(taskId, new RunningHandle(runningFuture, localCancelFlag));
    }

    /**
     * 注销已完成退出的本机运行任务句柄。
     *
     * @param taskId 任务主键
     */
    public void unregisterRunning(Long taskId) {
        if (taskId != null) {
            runningHandles.remove(taskId);
            localCancelledSignals.remove(taskId);
        }
    }

    /**
     * 置位本地取消、写入跨实例短标记并发送 Pub/Sub 唤醒中断，同时尝试立即中断本机执行句柄。
     *
     * @param taskId 任务主键
     */
    public void broadcastCancel(Long taskId) {
        if (taskId == null) {
            return;
        }
        localCancelledSignals.computeIfAbsent(taskId, k -> new AtomicBoolean(false)).set(true);
        interruptLocal(taskId);
        cancelBus.markAndBroadcastCancel(taskId);
    }

    /**
     * 立即中断本节点上正在执行的任务 Future（由取消入口或 Redis Pub/Sub 监听回调触发）。
     *
     * @param taskId 任务主键
     */
    public void interruptLocal(Long taskId) {
        if (taskId == null) {
            return;
        }
        localCancelledSignals.computeIfAbsent(taskId, k -> new AtomicBoolean(false)).set(true);
        RunningHandle handle = runningHandles.get(taskId);
        if (handle != null) {
            if (handle.localCancelFlag() != null) {
                handle.localCancelFlag().set(true);
            }
            if (handle.future() != null && !handle.future().isDone()) {
                handle.future().cancel(true);
            }
        }
    }

    /**
     * 向全节点广播并中断所有仍在运行的本机句柄（优雅停机调用）。
     *
     * @return 当前本节点仍在跟踪的任务数量
     */
    public int interruptAllLocal() {
        int count = 0;
        for (Long taskId : runningHandles.keySet()) {
            interruptLocal(taskId);
            count++;
        }
        return count;
    }

    /**
     * 返回当前本节点活跃登记的任务数量。
     *
     * @return 在跑句柄数
     */
    public int getRunningCount() {
        return runningHandles.size();
    }

    /**
     * 实时探测任务是否已收到取消信号（优先读本地原子位/中断状态，限频 500ms 探测共享取消标记防打穿 Redis）。
     *
     * @param taskId          任务主键
     * @param localCancelFlag 上下文关联的本地原子取消标志
     * @param lastProbeMs     上次探测远程标记时间戳缓存
     * @return 已收到取消信号返回 {@code true}
     */
    public boolean isCancelledThrottled(Long taskId, AtomicBoolean localCancelFlag, AtomicLong lastProbeMs) {
        if ((localCancelFlag != null && localCancelFlag.get()) || Thread.currentThread().isInterrupted()) {
            if (localCancelFlag != null) {
                localCancelFlag.set(true);
            }
            return true;
        }
        if (taskId == null) {
            return false;
        }
        AtomicBoolean localSignal = localCancelledSignals.get(taskId);
        if (localSignal != null && localSignal.get()) {
            if (localCancelFlag != null) {
                localCancelFlag.set(true);
            }
            return true;
        }
        long now = System.currentTimeMillis();
        long prev = lastProbeMs != null ? lastProbeMs.get() : 0L;
        if (now - prev >= REMOTE_PROBE_INTERVAL_MS && (lastProbeMs == null || lastProbeMs.compareAndSet(prev, now))) {
            if (cancelBus.isCancelledMarked(taskId)) {
                localCancelledSignals.computeIfAbsent(taskId, k -> new AtomicBoolean(false)).set(true);
                if (localCancelFlag != null) {
                    localCancelFlag.set(true);
                }
                return true;
            }
        }
        return false;
    }

    /**
     * 判断任务当前是否已具备取消信号（不节流，用于开跑前与收尾最终态判定）。
     *
     * @param taskId          任务主键
     * @param localCancelFlag 上下文原子位
     * @return 已取消返回 {@code true}
     */
    public boolean isCancelledImmediate(Long taskId, AtomicBoolean localCancelFlag) {
        if ((localCancelFlag != null && localCancelFlag.get()) || Thread.currentThread().isInterrupted()) {
            if (localCancelFlag != null) {
                localCancelFlag.set(true);
            }
            return true;
        }
        if (taskId == null) {
            return false;
        }
        AtomicBoolean localSignal = localCancelledSignals.get(taskId);
        if ((localSignal != null && localSignal.get()) || cancelBus.isCancelledMarked(taskId)) {
            if (localCancelFlag != null) {
                localCancelFlag.set(true);
            }
            return true;
        }
        return false;
    }

    private void handleRemoteCancelSignal(long taskId) {
        log.debug("收到任务取消广播信号: taskId={}", taskId);
        interruptLocal(taskId);
    }

    private record RunningHandle(Future<?> future, AtomicBoolean localCancelFlag) {
    }
}
