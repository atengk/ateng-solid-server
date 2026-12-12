package io.github.atengk.solid.ext.screen.schema;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code ScreenSchema v1} 卡片强类型白名单视觉属性模型（严格禁止裸图表 {@code option} 与脚本回调字段）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenWidgetVisualConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 覆盖显示单位
     */
    private String unit;

    /**
     * 小数保留位数（0 ~ 6）
     */
    private Integer decimals;

    /**
     * 主强调色
     */
    private String accentColor;

    /**
     * 多序列调色盘颜色集合
     */
    private List<String> colors;

    /**
     * 折线图是否开启平滑曲线
     */
    private Boolean smooth;

    /**
     * 折线图是否填充面积渐变
     */
    private Boolean areaStyle;

    /**
     * 是否展示图例
     */
    private Boolean showLegend;

    /**
     * 时序图最大渲染采样点数
     */
    private Integer maxPoints;

    /**
     * 告警阈值参考值
     */
    private BigDecimal thresholdWarn;

    /**
     * 严重阈值参考值
     */
    private BigDecimal thresholdDanger;

    /**
     * KPI 卡片是否展示环比趋势
     */
    private Boolean showTrend;

    /**
     * KPI 卡片是否展示副标题说明
     */
    private Boolean showSubtitle;

    /**
     * 排行榜最大展示条目数
     */
    private Integer topN;

    /**
     * 捕获反序列化阶段出现的未声明扩展键（如 option / formatter），交由校验器强制拦截
     */
    @JsonIgnore
    private final Set<String> unknownProperties = new LinkedHashSet<>();

    /**
     * 记录未知 JSON 属性键名以便校验期拒绝高危注入字段。
     *
     * @param name  未知属性键名
     * @param value 属性值
     */
    @JsonAnySetter
    public void recordUnknownProperty(String name, Object value) {
        if (name != null) {
            unknownProperties.add(name);
        }
    }
}
