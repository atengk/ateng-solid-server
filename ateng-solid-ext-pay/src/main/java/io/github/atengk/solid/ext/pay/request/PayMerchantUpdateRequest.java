package io.github.atengk.solid.ext.pay.request;

import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 编辑支付商户配置请求参数（商户编码与渠道类型不可变，敏感凭据留空保持原值）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PayMerchantUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 商户显示名称
     */
    @NotBlank(message = "商户名称不能为空")
    @Size(max = 120, message = "商户名称长度不能超过 120")
    private String merchantName;

    /**
     * 非敏感公开配置
     */
    private PayMerchantPublicConfig publicConfig;

    /**
     * 敏感凭据增量（留空保持原密文不变）
     */
    private PayMerchantSecretConfig secretConfig;

    /**
     * 显式要求清除的敏感字段名列表
     */
    private List<String> clearSecretFields;

    /**
     * 是否设为同租户同渠道默认商户
     */
    private Boolean isDefault;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
