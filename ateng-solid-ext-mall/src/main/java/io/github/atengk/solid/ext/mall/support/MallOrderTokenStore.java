package io.github.atengk.solid.ext.mall.support;

import java.time.Duration;

/**
 * C 端下单 {@code clientOrderToken} 会员维度防重去重键存储抽象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
public interface MallOrderTokenStore {

    /**
     * 原子预占防重去重键（已存在未过期时返回 {@code false}）。
     *
     * @param key 规范化去重键
     * @param ttl 有效期
     * @return 首次占键成功返回 {@code true}
     */
    boolean tryReserve(String key, Duration ttl);

    /**
     * 释放防重去重键（仅在下单事务异常回滚时调用以便买家重试）。
     *
     * @param key 规范化去重键
     */
    void release(String key);
}
