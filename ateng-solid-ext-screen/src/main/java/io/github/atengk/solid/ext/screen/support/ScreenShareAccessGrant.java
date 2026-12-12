package io.github.atengk.solid.ext.screen.support;

import java.io.Serial;
import java.io.Serializable;

/**
 * 公开免登录投屏解锁后颁发的只读访问票据绑定载荷。
 *
 * @param shareId          分享主键
 * @param screenId         大屏主键
 * @param tenantId         锁定所属租户主键
 * @param publishedVersion 解锁时绑定的已发布画布版本号
 * @param expiresAtEpochMs 访问票据过期时间戳（毫秒）
 * @author Ateng
 * @since 2026-12-12
 */
public record ScreenShareAccessGrant(
        Long shareId,
        Long screenId,
        Long tenantId,
        Integer publishedVersion,
        long expiresAtEpochMs
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
