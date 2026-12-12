package io.github.atengk.solid.ext.screen.schema;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * {@code ScreenSchema v1} 单个大屏栅格卡片节点契约（对齐 {@code GridLayoutItem<ScreenWidgetData>}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenWidgetConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 卡片在当前大屏内的唯一标识（同时作为 WS 下行更新的 widgetKey）
     */
    private String id;

    /**
     * 栅格起始列坐标（0 ~ 23）
     */
    private Integer x;

    /**
     * 栅格起始行坐标（>= 0）
     */
    private Integer y;

    /**
     * 栅格占据宽度（1 ~ 24，且 x + w <= 24）
     */
    private Integer w;

    /**
     * 栅格占据高度（1 ~ 60）
     */
    private Integer h;

    /**
     * 可选最小宽度（1 ~ 24）
     */
    private Integer minW;

    /**
     * 可选最小高度（1 ~ 60）
     */
    private Integer minH;

    /**
     * 是否锁定拖拽缩放
     */
    private Boolean locked = Boolean.FALSE;

    /**
     * 卡片绑定的业务指标与视觉白名单配置
     */
    private ScreenWidgetData data;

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
