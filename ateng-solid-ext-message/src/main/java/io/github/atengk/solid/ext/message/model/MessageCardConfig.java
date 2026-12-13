package io.github.atengk.solid.ext.message.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 群机器人交互卡片结构配置模型（映射 {@code ext_message_template.card_config_json} 与 {@code CardMessage}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class MessageCardConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 卡片顶栏颜色（映射 {@code CardColor}，默认 BLUE）
     */
    @Size(max = 32, message = "卡片主题色长度不能超过 32")
    private String headerColor;

    /**
     * 按钮排列方向（VERTICAL / HORIZONTAL，默认 VERTICAL）
     */
    @Size(max = 32, message = "按钮排版方向长度不能超过 32")
    private String btnOrientation;

    /**
     * 单行动整体跳转按钮文案（可选）
     */
    @Size(max = 64, message = "单行动按钮文案长度不能超过 64")
    private String singleActionText;

    /**
     * 单行动整体跳转 URL 模板（可选，支持扁平 ${var}）
     */
    @Size(max = 512, message = "单行动跳转链接长度不能超过 512")
    private String singleActionUrl;

    /**
     * 卡片封面主图 URL 模板（可选）
     */
    @Size(max = 512, message = "卡片主图链接长度不能超过 512")
    private String mainImageUrl;

    /**
     * 卡片交互操作按钮列表（默认空集合，空列表时不自动填充任何外部链接）
     */
    @Valid
    @Builder.Default
    private List<CardButtonItem> buttons = new ArrayList<>();

    /**
     * 单个交互卡片操作按钮定义。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CardButtonItem implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 按钮显示文案模板（支持扁平 ${var}）
         */
        @Size(max = 64, message = "按钮文案长度不能超过 64")
        private String text;

        /**
         * 按钮点击跳转 URL 模板（支持扁平 ${var}）
         */
        @Size(max = 512, message = "按钮跳转链接长度不能超过 512")
        private String url;

        /**
         * 按钮视觉类型（PRIMARY / DEFAULT / DANGER）
         */
        @Size(max = 32, message = "按钮样式类型长度不能超过 32")
        private String type;
    }
}
