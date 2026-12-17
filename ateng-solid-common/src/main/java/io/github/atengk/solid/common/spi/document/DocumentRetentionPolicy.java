package io.github.atengk.solid.common.spi.document;

/**
 * 生成产物保留策略（与审计台账正交，不实现 {@code IBaseEnum} 以避免暴露至内核枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentRetentionPolicy {

    /**
     * 试渲染临时件（默认 24 小时到期清理）
     */
    TRIAL_TEMP,

    /**
     * 常规标准件（默认 7 天到期清理）
     */
    STANDARD,

    /**
     * 永久归档件（产物与台账均永久免疫自动清理）
     */
    PERMANENT
}
