package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台新增终端应用请求（{@code appSecret} 仅写不回显并排除出 {@code toString()}）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MemberClientCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 渠道类型（支持 WECHAT_MP / WECHAT_APP / APPLE / MOBILE_APP，创建后不可变）
     */
    @NotBlank(message = "渠道类型不能为空")
    @Size(max = 32, message = "渠道类型长度不能超过 32")
    private String channelType;

    /**
     * 终端应用显示名称
     */
    @NotBlank(message = "应用名称不能为空")
    @Size(max = 120, message = "应用名称长度不能超过 120")
    private String clientName;

    /**
     * 外部应用 AppID（创建后不可变）
     */
    @NotBlank(message = "AppID 不能为空")
    @Size(max = 64, message = "AppID 长度不能超过 64")
    private String appId;

    /**
     * 终端应用密钥（WECHAT_MP / WECHAT_APP 新增必填，加密落库）
     */
    @ToString.Exclude
    @Size(max = 256, message = "AppSecret 长度不能超过 256")
    private String appSecret;

    /**
     * Apple 团队 ID（仅 APPLE 渠道使用，与 keyId/privateKeyPem 需全空或全填）
     */
    @Size(max = 64, message = "Apple Team ID 长度不能超过 64")
    private String appleTeamId;

    /**
     * Apple 私钥 Key ID（仅 APPLE 渠道使用，与 teamId/privateKeyPem 需全空或全填）
     */
    @Size(max = 64, message = "Apple Key ID 长度不能超过 64")
    private String appleKeyId;

    /**
     * Apple .p8 私钥 PEM 原文（仅写加密落库，永不明文回显，排除出 toString）
     */
    @ToString.Exclude
    @Size(max = 4096, message = "Apple 私钥长度不能超过 4096")
    private String applePrivateKeyPem;

    /**
     * 非敏感公开配置 JSON（可选）
     */
    private String publicConfigJson;

    /**
     * 是否开启平台聚合共享（0否 1是，仅 tenant_id = 0 允许设为 1）
     */
    @Min(value = 0, message = "platformShared 只能为 0 或 1")
    @Max(value = 1, message = "platformShared 只能为 0 或 1")
    private Integer platformShared;

    /**
     * 是否设为当前租户同渠道默认应用（0否 1是）
     */
    @Min(value = 0, message = "isDefault 只能为 0 或 1")
    @Max(value = 1, message = "isDefault 只能为 0 或 1")
    private Integer isDefault;

    /**
     * 状态（0启用 1停用，默认 0）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
