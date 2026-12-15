package io.github.atengk.solid.ext.sso.server.storage.request;

import lombok.Data;

/**
 * 管理台授权同意记录分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class SsoGrantPageQuery {

    private long current = 1L;
    private long size = 10L;
    private String clientId;
    private Long userId;

    /**
     * 获取安全的页码（最小值 1）。
     *
     * @return 安全页码
     */
    public long safeCurrent() {
        return Math.max(current, 1L);
    }

    /**
     * 获取安全的分页大小（限制 1~100）。
     *
     * @return 安全每页条数
     */
    public long safeSize() {
        if (size <= 0L) {
            return 10L;
        }
        return Math.min(size, 100L);
    }
}
