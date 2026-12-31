package io.github.atengk.solid.ext.portal.job;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.concurrent.TimeUnit;

/**
 * 门户定时扫表任务集群单点非阻塞短锁支撑接口（隔离可选 Redisson 依赖，无 Redis 单机自动放行）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
public interface PortalClusterLockSupport {

    /**
     * 尝试以非阻塞短租约模式抢占指定定时任务槽锁，避免多副本并发重复扫表。
     *
     * @param lockName    任务锁名
     * @param leaseMillis 租约时长（毫秒）
     * @return 抢占成功返回 {@code true}
     */
    boolean tryAcquire(String lockName, long leaseMillis);

    /**
     * 单机无分布式锁时的默认放行实现。
     */
    final class LocalNoopLockSupport implements PortalClusterLockSupport {

        @Override
        public boolean tryAcquire(String lockName, long leaseMillis) {
            return true;
        }
    }

    /**
     * 基于 Redisson 的集群短租约互斥锁实现。
     */
    final class RedissonLockSupport implements PortalClusterLockSupport {

        private static final String LOCK_KEY_PREFIX = "solid:ext:portal:job:lock:";

        private final RedissonClient redissonClient;

        public RedissonLockSupport(RedissonClient redissonClient) {
            this.redissonClient = redissonClient;
        }

        @Override
        public boolean tryAcquire(String lockName, long leaseMillis) {
            RLock lock = redissonClient.getLock(LOCK_KEY_PREFIX + lockName);
            try {
                return lock.tryLock(0L, Math.max(1_000L, leaseMillis), TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }
}
