package io.github.atengk.solid.ext.screen.schema;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code ScreenSchema v1} 强类型大屏画布顶层契约模型。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenSchema implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Schema 版本号（固定为 1）
     */
    private Integer version = 1;

    /**
     * 画布全局几何与主题配置
     */
    private ScreenCanvasConfig canvas = new ScreenCanvasConfig();

    /**
     * 大屏栅格卡片集合
     */
    private List<ScreenWidgetConfig> widgets = new ArrayList<>();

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
