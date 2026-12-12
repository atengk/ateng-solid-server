package io.github.atengk.solid.ext.screen.realtime;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.concurrent.TimeUnit;

/**
 * 大屏采样集群单点抢占非阻塞短锁支撑接口，隔离可选 Redisson 依赖。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface ScreenClusterLockSupport {

    /**
     * 尝试以非阻塞方式抢占指定采样槽的短租约互斥锁（租约到期自动释放，避免节点时钟偏差引起重复采样）。
     *
     * @param slotKey      去重采样槽键
     * @param leaseMillis  短锁租约时长（毫秒）
     * @return 抢占成功返回 {@code true}，已被其他副本抢占返回 {@code false}
     */
    boolean tryAcquireSamplingSlot(String slotKey, long leaseMillis);

    /**
     * 单机默认放行实现（无分布式锁组件时始终允许本地节点采样）。
     *
     * @author Ateng
     * @since 2026-12-12
     */
    final class LocalNoopLockSupport implements ScreenClusterLockSupport {

        @Override
        public boolean tryAcquireSamplingSlot(String slotKey, long leaseMillis) {
            return true;
        }
    }

    /**
     * 基于 Redisson 分布式锁的集群单点采集槽抢占实现。
     *
     * @author Ateng
     * @since 2026-12-12
     */
    final class RedissonSlotLockSupport implements ScreenClusterLockSupport {

        private static final String LOCK_KEY_PREFIX = "solid:ext:screen:sample:lock:";

        private final RedissonClient redissonClient;

        /**
         * 构造 Redisson 采样槽短锁支撑实现。
         *
         * @param redissonClient Redisson 客户端实例
         */
        public RedissonSlotLockSupport(RedissonClient redissonClient) {
            this.redissonClient = redissonClient;
        }

        @Override
        public boolean tryAcquireSamplingSlot(String slotKey, long leaseMillis) {
            RLock lock = redissonClient.getLock(LOCK_KEY_PREFIX + slotKey);
            try {
                return lock.tryLock(0L, Math.max(100L, leaseMillis), TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }
}
