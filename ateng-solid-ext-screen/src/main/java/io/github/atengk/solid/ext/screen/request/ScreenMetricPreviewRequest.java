package io.github.atengk.solid.ext.screen.request;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 设计器按需指标预览查询请求模型（兼容单卡片扁平传参或批量 {@code items} 查询）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenMetricPreviewRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 单项便捷预览时的卡片标识
     */
    private String widgetKey;

    /**
     * 单项便捷预览时的白名单指标编码
     */
    private String metricCode;

    /**
     * 单项便捷预览时的参数映射
     */
    private Map<String, Object> params;

    /**
     * 批量按需预览指标列表
     */
    private List<PreviewItem> items;

    /**
     * 单项按需指标预览入参。
     *
     * @author Ateng
     * @since 2026-12-12
     */
    @Data
    public static class PreviewItem implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 卡片标识
         */
        private String widgetKey;

        /**
         * 白名单指标编码
         */
        private String metricCode;

        /**
         * 指标过滤参数
         */
        private Map<String, Object> params;
    }
}
