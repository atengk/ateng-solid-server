package io.github.atengk.solid.common.spi.auth;

import java.io.Serial;
import java.io.Serializable;

/**
 * 认证域解析与可用性校验通过后的轻量租户摘要值对象（定义于公共层以避免反向依赖 {@code system-api}）。
 *
 * @param tenantId   租户主键
 * @param tenantCode 租户业务编码
 * @param tenantName 租户名称
 *
 * @author Ateng
 * @since 2026-12-07
 */
public record ResolvedAuthTenant(
        Long tenantId,
        String tenantCode,
        String tenantName
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
