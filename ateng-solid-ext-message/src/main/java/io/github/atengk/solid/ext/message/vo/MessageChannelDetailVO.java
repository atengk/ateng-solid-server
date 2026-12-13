package io.github.atengk.solid.ext.message.vo;

import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 消息渠道详情视图对象（回显完整公开配置与只读凭据脱敏状态）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageChannelDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 渠道主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 渠道显示名称
     */
    private String channelName;

    /**
     * 渠道唯一编码
     */
    private String channelCode;

    /**
     * 通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）
     */
    private String channelType;

    /**
     * 细分厂商编码
     */
    private String providerCode;

    /**
     * 非敏感公开配置
     */
    private MessageChannelPublicConfig publicConfig;

    /**
     * 只读脱敏凭据状态摘要
     */
    private MessageChannelSecretStatusVO secretStatus;

    /**
     * 是否租户内该通道默认渠道（0 否，1 是）
     */
    private Integer isDefault;

    /**
     * 是否平台共享兜底渠道（0 否，1 是）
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
