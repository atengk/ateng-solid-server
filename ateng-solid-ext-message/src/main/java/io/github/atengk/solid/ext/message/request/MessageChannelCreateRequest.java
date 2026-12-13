package io.github.atengk.solid.ext.message.request;

import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 新增消息渠道请求模型。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageChannelCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 渠道显示名称
     */
    @NotBlank(message = "渠道名称不能为空")
    @Size(max = 120, message = "渠道名称长度不能超过 120")
    private String channelName;

    /**
     * 渠道唯一编码（租户内唯一，创建后不可变）
     */
    @NotBlank(message = "渠道编码不能为空")
    @Size(max = 64, message = "渠道编码长度不能超过 64")
    @Pattern(regexp = "^[a-z0-9][a-z0-9_-]{0,63}$", message = "渠道编码仅允许小写字母、数字、下划线或短横线，且须以字母或数字开头")
    private String channelCode;

    /**
     * 通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）
     */
    @NotBlank(message = "通道类型不能为空")
    @Size(max = 32, message = "通道类型长度不能超过 32")
    private String channelType;

    /**
     * 细分厂商编码（可选）
     */
    @Size(max = 64, message = "厂商编码长度不能超过 64")
    private String providerCode;

    /**
     * 非敏感公开配置
     */
    @NotNull(message = "渠道公开配置不能为空")
    private MessageChannelPublicConfig publicConfig;

    /**
     * 敏感凭据配置
     */
    @NotNull(message = "渠道凭据配置不能为空")
    private MessageChannelSecretConfig secretConfig;

    /**
     * 是否设为租户内该通道默认渠道（0 否，1 是；默认 0）
     */
    @Min(value = 0, message = "isDefault 取值只能为 0 或 1")
    @Max(value = 1, message = "isDefault 取值只能为 0 或 1")
    private Integer isDefault = 0;

    /**
     * 是否作为平台共享兜底渠道（0 否，1 是；仅平台租户 SMS/EMAIL 允许）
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
