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
 * 后台编辑终端应用请求（锁定渠道与 AppID 不可变，{@code appSecret} 留空代表保持原密文不覆盖）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MemberClientUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 若传入则校验与既有记录一致（不可修改）
     */
    @Size(max = 32, message = "渠道类型长度不能超过 32")
    private String channelType;

    /**
     * 若传入则校验与既有记录一致（不可修改）
     */
    @Size(max = 64, message = "AppID 长度不能超过 64")
    private String appId;

    /**
     * 终端应用显示名称
     */
    @NotBlank(message = "应用名称不能为空")
    @Size(max = 120, message = "应用名称长度不能超过 120")
    private String clientName;

    /**
     * 可选新密钥（留空或纯空白表示保留原密文不覆盖）
     */
    @ToString.Exclude
    @Size(max = 256, message = "AppSecret 长度不能超过 256")
    private String appSecret;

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
     * 是否设为默认应用（0否 1是）
     */
    @Min(value = 0, message = "isDefault 只能为 0 或 1")
    @Max(value = 1, message = "isDefault 只能为 0 或 1")
    private Integer isDefault;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
