package io.github.atengk.solid.common.spi.open;

import java.io.Serial;
import java.io.Serializable;

/**
 * 开放平台可授权 API Scope 目录条目定义。
 *
 * @param scope       Scope 唯一编码（如 {@code "open:ping:read"}）
 * @param group       所属业务分组名称
 * @param label       管理台展示名称
 * @param description 权限用途描述
 *
 * @author Ateng
 * @since 2026-12-12
 */
public record OpenPlatformScopeDefinition(
        String scope,
        String group,
        String label,
        String description
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
