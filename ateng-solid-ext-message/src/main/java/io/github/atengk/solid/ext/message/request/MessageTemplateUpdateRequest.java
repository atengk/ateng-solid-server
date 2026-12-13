package io.github.atengk.solid.ext.message.request;

import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 编辑消息模板请求模型（{@code templateCode} 与 {@code channelType} 创建后不可修改）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageTemplateUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板显示名称
     */
    @NotBlank(message = "模板名称不能为空")
    @Size(max = 120, message = "模板名称长度不能超过 120")
    private String templateName;

    /**
     * 若回传，须与原模板编码一致（禁止修改）
     */
    private String templateCode;

    /**
     * 若回传，须与原通道类型一致（禁止修改）
     */
    private String channelType;

    /**
     * 可选绑定的同租户同类型渠道主键（传 {@code null} 解除绑定）
     */
    private Long channelId;

    /**
     * 正文体裁（TEXT / MARKDOWN / CARD / HTML）
     */
    @NotBlank(message = "正文体裁不能为空")
    @Size(max = 32, message = "正文体裁长度不能超过 32")
    private String contentType;

    /**
     * 云短信厂商审核模板标识
     */
    @Size(max = 128, message = "云短信厂商模板 ID 长度不能超过 128")
    private String providerTemplateId;

    /**
     * 标题/邮件主题/卡片标题模板
     */
    @Size(max = 255, message = "标题模板长度不能超过 255")
    private String titleTemplate;

    /**
     * 正文/预览内容模板
     */
    @NotBlank(message = "正文模板内容不能为空")
    @Size(max = 65535, message = "正文模板长度不能超过 65535")
    private String contentTemplate;

    /**
     * 声明变量 Schema 列表
     */
    @Valid
    private List<MessageTemplateVariableSchema> variableSchema;

    /**
     * 交互卡片结构配置
     */
    @Valid
    private MessageCardConfig cardConfig;

    /**
     * 群机器人是否允许显式 @所有人（0 禁止，1 允许）
     */
    @Min(value = 0, message = "allowMentionAll 取值只能为 0 或 1")
    @Max(value = 1, message = "allowMentionAll 取值只能为 0 或 1")
    private Integer allowMentionAll = 0;

    /**
     * 是否允许平台共享兜底（0 否，1 是）
     */
    @Min(value = 0, message = "platformShared 取值只能为 0 或 1")
    @Max(value = 1, message = "platformShared 取值只能为 0 或 1")
    private Integer platformShared = 0;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;

    /**
     * 乐观锁版本号
     */
    private Integer version;
}
