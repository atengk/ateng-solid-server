package io.github.atengk.solid.ext.screen.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 大屏整屏首帧或降级轮询批量指标快照视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenSnapshotVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 大屏主键
     */
    private Long screenId;

    /**
     * 运行模式（published 或 draft）
     */
    private String mode;

    /**
     * 采样画布对应版本号
     */
    private Integer version;

    /**
     * 批量快照生成时间戳（ISO-8601）
     */
    private String sampledAt;

    /**
     * 各卡片指标采集结果集合
     */
    private List<ScreenWidgetMetricResultVO> items;
}
