package io.github.atengk.solid.ext.sso.server.storage.support;

import java.util.function.Supplier;

/**
 * 首次自生平台 RSA-2048 主签名密钥互斥锁抽象（生产使用 Redisson 分布式锁，离线测试降级进程内锁）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@FunctionalInterface
public interface SsoJwkInitLock {

    /**
     * 在互斥锁保护下执行密钥初始化或检查操作。
     *
     * @param action 受保护操作
     * @param <T>    返回值类型
     * @return 操作返回值
     */
    <T> T executeWithLock(Supplier<T> action);
}
