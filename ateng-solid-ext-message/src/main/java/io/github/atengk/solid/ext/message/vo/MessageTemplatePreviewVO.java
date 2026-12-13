package io.github.atengk.solid.ext.message.vo;

import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 后端权威模板渲染预览结果视图对象。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageTemplatePreviewVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 经过分通道防注入转义渲染后的标题或邮件主题
     */
    private String renderedSubject;

    /**
     * 经过分通道防注入转义渲染后的正文内容（HTML 邮件由前端置入沙箱 iframe 渲染）
     */
    private String renderedContent;

    /**
     * 经过渲染与危险协议清理后的交互卡片结构（仅 {@code CARD} 体裁非空）
     */
    private MessageCardConfig renderedCard;

    /**
     * 既未显式传入也无示例值/默认值的未解析变量名清单
     */
    private List<String> missingVariables;
}
