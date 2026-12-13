package io.github.atengk.solid.ext.message.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 多通道消息触达渠道持久层实体（映射 {@code ext_message_channel}，敏感凭据列启用 {@link StrictEncryptTypeHandler} 严格加密）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"secretConfigJson"})
@TableName(value = "ext_message_channel", autoResultMap = true)
public class ExtMessageChannel extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（0 为平台默认租户）
     */
    private Long tenantId;

    /**
     * 渠道显示名称
     */
    private String channelName;

    /**
     * 渠道唯一编码（租户内唯一，创建后不可变）
     */
    private String channelCode;

    /**
     * 通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）
     */
    private String channelType;

    /**
     * 细分厂商编码（如 aliyun / tencent / smtp 等，群机器人与通道同名）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String providerCode;

    /**
     * 非敏感公开配置 JSON（主机/端口/签名/发件人/频控/日配额等）
     */
    private String publicConfigJson;

    /**
     * 严格加密敏感凭据 JSON（Webhook URL/Secret/AKSecret/SMTP 口令等，v1: 密文）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String secretConfigJson;

    /**
     * 是否租户内该通道默认渠道（0 否，1 是；同租户同类型互斥唯一）
     */
    private Integer isDefault;

    /**
     * 是否允许作为平台共享兜底渠道（0 否，1 是；仅 tenant_id = 0 的 SMS/EMAIL 允许设为 1）
     */
    private Integer platformShared;

    /**
     * 状态（0 正常，1 停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
