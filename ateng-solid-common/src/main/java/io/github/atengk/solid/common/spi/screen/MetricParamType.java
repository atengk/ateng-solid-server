package io.github.atengk.solid.common.spi.screen;

/**
 * 白名单大屏指标入参 Schema 参数类型枚举。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public enum MetricParamType {

    /** 字符串文本 */
    STRING,

    /** 整数数值 */
    INTEGER,

    /** 小数数值 */
    DECIMAL,

    /** 布尔开关 */
    BOOLEAN,

    /** 受限枚举值 */
    ENUM
}
