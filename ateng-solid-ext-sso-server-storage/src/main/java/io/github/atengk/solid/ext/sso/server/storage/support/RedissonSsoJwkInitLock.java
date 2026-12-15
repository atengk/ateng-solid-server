package io.github.atengk.solid.ext.sso.server.storage.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 基于 Redisson {@link RLock} 的跨副本平台 JWK 初始化分布式互斥锁实现。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class RedissonSsoJwkInitLock implements SsoJwkInitLock {

    private static final long WAIT_SECONDS = 10L;
    private static final long LEASE_SECONDS = 30L;

    private final RedissonClient redissonClient;
    private final SolidExtSsoServerProperties properties;

    @Override
    public <T> T executeWithLock(Supplier<T> action) {
        RLock lock = redissonClient.getLock(properties.getJwkInitLockKey());
        boolean acquired = false;
        try {
            acquired = lock.tryLock(WAIT_SECONDS, LEASE_SECONDS, TimeUnit.SECONDS);
            if (!acquired) {
                throw new BusinessException(ExtSsoServerResultCode.JWK_SIGN_FAILED, "获取签名密钥初始化分布式锁超时");
            }
            return action.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ExtSsoServerResultCode.JWK_SIGN_FAILED, "等待签名密钥初始化分布式锁时被中断", ex);
        } finally {
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
