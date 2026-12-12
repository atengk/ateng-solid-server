package io.github.atengk.solid.ext.screen.vo;

import io.github.atengk.solid.common.spi.screen.ScreenMetricDefinition;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 分组大屏白名单指标目录视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ScreenMetricGroupVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 指标分组名称
     */
    private String group;

    /**
     * 所属分组的指标定义列表
     */
    private List<ScreenMetricDefinition> metrics;
}
