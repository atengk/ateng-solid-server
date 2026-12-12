package io.github.atengk.solid.ext.screen.schema;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * {@code ScreenSchema v1} 大屏卡片业务数据与白名单指标绑定配置。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenWidgetData implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 卡片标题文本
     */
    private String title;

    /**
     * 卡片视觉形态编码（kpi / line / bar / pie / gauge / rank）
     */
    private String cardType;

    /**
     * 白名单指标编码
     */
    private String metricCode;

    /**
     * 白名单过滤参数映射
     */
    private Map<String, Object> params = new LinkedHashMap<>();

    /**
     * 期望采样刷新周期（秒，受指标声明的 minIntervalSeconds 下限约束）
     */
    private Integer refreshIntervalSec;

    /**
     * 强类型白名单视觉样式配置
     */
    private ScreenWidgetVisualConfig visualConfig = new ScreenWidgetVisualConfig();

    /**
     * 捕获反序列化阶段出现的未声明扩展键，交由校验器统一拦截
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
