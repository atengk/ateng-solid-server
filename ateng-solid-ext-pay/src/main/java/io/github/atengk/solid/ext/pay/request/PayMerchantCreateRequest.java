package io.github.atengk.solid.ext.pay.request;

import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 新增支付商户配置请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PayMerchantCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 商户显示名称
     */
    @NotBlank(message = "商户名称不能为空")
    @Size(max = 120, message = "商户名称长度不能超过 120")
    private String merchantName;

    /**
     * 租户内唯一编码（创建后不可变）
     */
    @NotBlank(message = "商户编码不能为空")
    @Size(max = 64, message = "商户编码长度不能超过 64")
    private String merchantCode;

    /**
     * 支付渠道类型（WECHAT_PAY / ALIPAY / MOCK，创建后不可变）
     */
    @NotBlank(message = "支付渠道类型不能为空")
    @Size(max = 32, message = "支付渠道类型长度不能超过 32")
    private String channelType;

    /**
     * 非敏感公开配置
     */
    private PayMerchantPublicConfig publicConfig;

    /**
     * 敏感凭据配置（仅入库加密，MOCK 留空自动生成 32B 密钥）
     */
    private PayMerchantSecretConfig secretConfig;

    /**
     * 是否设为同租户同渠道默认商户
     */
    private Boolean isDefault = Boolean.FALSE;

    /**
     * 初始是否启用（默认启用）
     */
    private Boolean enabled = Boolean.TRUE;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
