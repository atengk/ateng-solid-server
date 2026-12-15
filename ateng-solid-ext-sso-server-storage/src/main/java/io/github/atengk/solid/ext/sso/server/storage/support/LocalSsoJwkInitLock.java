package io.github.atengk.solid.ext.sso.server.storage.support;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 单机进程内 {@link ReentrantLock} 兜底实现（仅用于未装配 Redisson 的本地/离线测试环境，避免虚拟线程 Pinning）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class LocalSsoJwkInitLock implements SsoJwkInitLock {

    private final ReentrantLock lock = new ReentrantLock();

    @Override
    public <T> T executeWithLock(Supplier<T> action) {
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }
}
