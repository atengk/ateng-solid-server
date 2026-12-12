package io.github.atengk.solid.common.spi.screen;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 大屏指标白名单参数定义，约束前端物料属性表单渲染与服务端入参清洗边界。
 *
 * @param name         参数键名
 * @param label        展示名称
 * @param type         参数数据类型
 * @param required     是否必填
 * @param defaultValue 默认值（需与 {@link MetricParamType} 兼容）
 * @param enumValues   当 {@code type == ENUM} 时允许的可选枚举值集合
 * @param description  参数说明
 * @author Ateng
 * @since 2026-12-12
 */
public record MetricParamDefinition(
        String name,
        String label,
        MetricParamType type,
        boolean required,
        Object defaultValue,
        List<String> enumValues,
        String description
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public MetricParamDefinition {
        enumValues = enumValues == null ? List.of() : List.copyOf(enumValues);
    }
}
