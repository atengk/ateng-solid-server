package io.github.atengk.solid.ext.ai.enums;

/**
 * AI 双层硬配额策略作用域内部枚举。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiQuotaScopeType {

    /**
     * 租户默认总配额与全员默认单用户限额基线（{@code target_user_id = 0}）
     */
    TENANT_DEFAULT,

    /**
     * 针对特定用户的个人硬配额特例覆盖（{@code target_user_id > 0}）
     */
    USER_OVERRIDE
}
