package io.github.atengk.solid.ext.i18n.runtime.scope;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.i18n.spi.I18nScopeResolver;
import io.github.atengk.solid.common.constant.SolidConstants;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 租户感知的多语言作用域解析器。
 *
 * <p>平台租户或无租户上下文仅解析平台基线 {@code ["0"]}；普通或观察态租户返回 {@code [tenantId, "0"]}，
 * 配合底座 {@code DynamicMessageSource#getEffectiveMessages} 倒序合并实现租户覆写压在平台基线之上。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class TenantAwareI18nScopeResolver implements I18nScopeResolver {

    /**
     * 平台基线作用域标识（对齐平台默认租户 ID {@code 0}）
     */
    public static final String PLATFORM_SCOPE = String.valueOf(SolidConstants.PLATFORM_TENANT_ID);

    @Override
    public List<String> resolveScopes() {
        String tenantId = TenantContextHolder.getTenantId();
        if (!StringUtils.hasText(tenantId)) {
            return List.of(PLATFORM_SCOPE);
        }
        String normalized = tenantId.trim();
        if (PLATFORM_SCOPE.equals(normalized)) {
            return List.of(PLATFORM_SCOPE);
        }
        return List.of(normalized, PLATFORM_SCOPE);
    }
}
