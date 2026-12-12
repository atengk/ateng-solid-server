package io.github.atengk.solid.common.spi.open;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 当前入站开放 API 请求已验权通过的权威应用主体快照（不可变）。
 *
 * @param appId    应用主键
 * @param appKey   应用公钥标识（{@code ak_} 前缀）
 * @param appName  应用名称
 * @param tenantId 应用所属权威工作租户主键
 * @param scopes   应用已授权 Scope 不可变集合
 *
 * @author Ateng
 * @since 2026-12-12
 */
public record OpenAppPrincipal(
        Long appId,
        String appKey,
        String appName,
        Long tenantId,
        Set<String> scopes
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public OpenAppPrincipal {
        scopes = (scopes == null || scopes.isEmpty())
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(scopes));
    }
}
