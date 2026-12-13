package io.github.atengk.solid.ext.message.request;

import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 新增消息模板请求模型。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageTemplateCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板显示名称
     */
    @NotBlank(message = "模板名称不能为空")
    @Size(max = 120, message = "模板名称长度不能超过 120")
    private String templateName;

    /**
     * 模板唯一编码（租户内唯一，创建后不可变）
     */
    @NotBlank(message = "模板编码不能为空")
    @Size(max = 64, message = "模板编码长度不能超过 64")
    @Pattern(regexp = "^[a-z0-9][a-z0-9_-]{0,63}$", message = "模板编码仅允许小写字母、数字、下划线或短横线，且须以字母或数字开头")
    private String templateCode;

    /**
     * 适用通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）
     */
    @NotBlank(message = "适用通道类型不能为空")
    @Size(max = 32, message = "通道类型长度不能超过 32")
    private String channelType;

    /**
     * 可选绑定的同租户同类型默认渠道主键
     */
    private Long channelId;

    /**
     * 正文体裁（TEXT / MARKDOWN / CARD / HTML）
     */
    @NotBlank(message = "正文体裁不能为空")
    @Size(max = 32, message = "正文体裁长度不能超过 32")
    private String contentType;

    /**
     * 云短信厂商审核模板标识（SMS 通道可选）
     */
    @Size(max = 128, message = "云短信厂商模板 ID 长度不能超过 128")
    private String providerTemplateId;

    /**
     * 标题/邮件主题/卡片标题模板（支持扁平 ${var}）
     */
    @Size(max = 255, message = "标题模板长度不能超过 255")
    private String titleTemplate;

    /**
     * 正文/预览内容模板（仅支持扁平 ${var}）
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
     * 交互卡片结构配置（{@code contentType = CARD} 时使用）
     */
    @Valid
    private MessageCardConfig cardConfig;

    /**
     * 群机器人是否允许显式 @所有人（0 禁止，1 允许；默认 0）
     */
    @Min(value = 0, message = "allowMentionAll 取值只能为 0 或 1")
    @Max(value = 1, message = "allowMentionAll 取值只能为 0 或 1")
    private Integer allowMentionAll = 0;

    /**
     * 是否允许作为平台共享兜底模板（0 否，1 是；仅平台默认租户 SMS/EMAIL 允许）
     */
    @Min(value = 0, message = "platformShared 取值只能为 0 或 1")
    @Max(value = 1, message = "platformShared 取值只能为 0 或 1")
    private Integer platformShared = 0;

    /**
     * 状态（0 正常，1 停用；默认 0）
     */
    @Min(value = 0, message = "status 取值只能为 0 或 1")
    @Max(value = 1, message = "status 取值只能为 0 或 1")
    private Integer status = 0;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
