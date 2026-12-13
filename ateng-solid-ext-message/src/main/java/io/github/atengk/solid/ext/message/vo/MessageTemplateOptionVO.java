package io.github.atengk.solid.ext.message.vo;

import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 启用态消息模板下拉选项视图对象（携带 {@code variableSchema} 供发信抽屉动态生成变量表单）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageTemplateOptionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板主键
     */
    private Long id;

    /**
     * 模板显示名称
     */
    private String templateName;

    /**
     * 模板唯一编码
     */
    private String templateCode;

    /**
     * 适用通道类型
     */
    private String channelType;

    /**
     * 默认绑定渠道主键
     */
    private Long channelId;

    /**
     * 正文体裁
     */
    private String contentType;

    /**
     * 云短信厂商模板标识
     */
    private String providerTemplateId;

    /**
     * 是否允许群机器人 @所有人（0 否，1 是）
     */
    private Integer allowMentionAll;

    /**
     * 声明变量 Schema 列表
     */
    private List<MessageTemplateVariableSchema> variableSchema;
}
