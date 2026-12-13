package io.github.atengk.solid.ext.message.request;

import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 后端唯一权威消息模板渲染预览请求模型（执行真实 {@code TemplateRenderUtil} 分通道防注入转义）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageTemplatePreviewRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 适用通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）
     */
    @NotBlank(message = "适用通道类型不能为空")
    @Size(max = 32, message = "通道类型长度不能超过 32")
    private String channelType;

    /**
     * 正文体裁（TEXT / MARKDOWN / CARD / HTML）
     */
    @NotBlank(message = "正文体裁不能为空")
    @Size(max = 32, message = "正文体裁长度不能超过 32")
    private String contentType;

    /**
     * 标题/邮件主题/卡片标题模板
     */
    @Size(max = 255, message = "标题模板长度不能超过 255")
    private String titleTemplate;

    /**
     * 正文模板内容
     */
    @NotBlank(message = "正文模板内容不能为空")
    @Size(max = 65535, message = "正文模板长度不能超过 65535")
    private String contentTemplate;

    /**
     * 变量声明 Schema 列表（未显式传入调试值时依次回退 exampleValue / defaultValue）
     */
    @Valid
    private List<MessageTemplateVariableSchema> variableSchema;

    /**
     * 交互卡片扩展结构配置
     */
    @Valid
    private MessageCardConfig cardConfig;

    /**
     * 前端编辑区当前填入的调试变量值映射
     */
    private Map<String, String> variables;
}
