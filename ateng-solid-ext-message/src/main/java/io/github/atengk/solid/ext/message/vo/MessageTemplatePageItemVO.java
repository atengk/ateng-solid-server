package io.github.atengk.solid.ext.message.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 消息模板分页列表项视图对象。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageTemplatePageItemVO implements Serializable {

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
     * 更新时间
     */
    private LocalDateTime updateTime;
}
