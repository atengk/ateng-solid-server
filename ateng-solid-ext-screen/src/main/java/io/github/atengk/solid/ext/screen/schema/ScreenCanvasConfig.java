package io.github.atengk.solid.ext.screen.schema;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * {@code ScreenSchema v1} 画布尺寸、24 列栅格与视觉主题白名单配置。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenCanvasConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 基准设计宽度（px，范围 640 ~ 7680）
     */
    private Integer width = 1920;

    /**
     * 基准设计高度（px，范围 480 ~ 4320）
     */
    private Integer height = 1080;

    /**
     * 栅格列数（固定为 24）
     */
    private Integer columns = 24;

    /**
     * 栅格基准行高（px，范围 20 ~ 200）
     */
    private Integer rowHeight = 40;

    /**
     * 卡片间距（px，范围 0 ~ 48）
     */
    private Integer gap = 12;

    /**
     * 屏幕自适应缩放模式（fit / width / fill）
     */
    private String scaleMode = "fit";

    /**
     * 画布主题编码（ateng-screen-dark / ateng-dark / ateng-light）
     */
    private String theme = "ateng-screen-dark";

    /**
     * 画布背景色
     */
    private String backgroundColor = "#070b14";

    /**
     * 是否渲染顶部标题栏
     */
    private Boolean showHeader = Boolean.TRUE;

    /**
     * 画布副标题说明
     */
    private String subtitle;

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
