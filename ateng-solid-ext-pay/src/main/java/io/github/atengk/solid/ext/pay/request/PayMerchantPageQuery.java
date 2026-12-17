package io.github.atengk.solid.ext.pay.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 支付商户配置分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class PayMerchantPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 商户名称模糊关键字
     */
    @Size(max = 120, message = "商户名称长度不能超过 120")
    private String merchantName;

    /**
     * 商户编码模糊关键字
     */
    @Size(max = 64, message = "商户编码长度不能超过 64")
    private String merchantCode;

    /**
     * 支付渠道类型精确筛选（WECHAT_PAY / ALIPAY / MOCK）
     */
    @Size(max = 32, message = "渠道类型长度不能超过 32")
    private String channelType;

    /**
     * 状态筛选（0 启用，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;
}
