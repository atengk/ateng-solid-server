package io.github.atengk.solid.ext.message.vo;

import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 消息模板详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageTemplateDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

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
     * 绑定渠道主键（可空）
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
     * 标题/主题模板
     */
    private String titleTemplate;

    /**
     * 正文模板
     */
    private String contentTemplate;

    /**
     * 声明变量 Schema 列表
     */
    private List<MessageTemplateVariableSchema> variableSchema;

    /**
     * 交互卡片结构配置
     */
    private MessageCardConfig cardConfig;

    /**
     * 是否允许群机器人 @所有人（0 否，1 是）
     */
    private Integer allowMentionAll;

    /**
     * 是否允许平台共享兜底（0 否，1 是）
     */
    private Integer platformShared;

    /**
     * 状态（0 正常，1 停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    private String remark;

    /**
     * 乐观锁版本号
     */
    private Integer version;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新人
     */
    private String updateBy;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
