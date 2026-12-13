package io.github.atengk.solid.ext.message.request;

import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 编辑消息渠道请求模型（{@code channelCode} 与 {@code channelType} 创建后不可修改；{@code secretConfig} 中留空字段保留原值）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageChannelUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 渠道显示名称
     */
    @NotBlank(message = "渠道名称不能为空")
    @Size(max = 120, message = "渠道名称长度不能超过 120")
    private String channelName;

    /**
     * 若前端回传，必须与原值一致（禁止篡改）
     */
    private String channelCode;

    /**
     * 若前端回传，必须与原值一致（禁止篡改）
     */
    private String channelType;

    /**
     * 细分厂商编码
     */
    @Size(max = 64, message = "厂商编码长度不能超过 64")
    private String providerCode;

    /**
     * 非敏感公开配置
     */
    @NotNull(message = "渠道公开配置不能为空")
    private MessageChannelPublicConfig publicConfig;

    /**
     * 增量覆盖的敏感凭据（为 null 或字段为空白时保留原库密文）
     */
    private MessageChannelSecretConfig secretConfig;

    /**
     * 是否显式清除已存储的群机器人加签密钥
     */
    private boolean clearWebhookSecret;

    /**
     * 是否显式清除已存储的短信 AccessKeySecret
     */
    private boolean clearAccessKeySecret;

    /**
     * 是否显式清除已存储的 SMTP 密码
     */
    private boolean clearPassword;

    /**
     * 是否显式清除已存储的 SMTP XOAUTH2 令牌
     */
    private boolean clearAccessToken;

    /**
     * 是否设为默认渠道（0 否，1 是）
     */
    @Min(value = 0, message = "isDefault 取值只能为 0 或 1")
    @Max(value = 1, message = "isDefault 取值只能为 0 或 1")
    private Integer isDefault = 0;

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
