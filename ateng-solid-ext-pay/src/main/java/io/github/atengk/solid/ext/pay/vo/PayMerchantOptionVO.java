package io.github.atengk.solid.ext.pay.vo;

import java.io.Serial;
import java.io.Serializable;

/**
 * 启用态支付商户精简下拉选项视图。
 *
 * @param id           商户主键
 * @param merchantCode 逻辑商户编码
 * @param merchantName 商户显示名称
 * @param channelType  支付渠道类型
 * @param isDefault    是否同渠道默认商户
 * @author Ateng
 * @since 2026-12-17
 */
public record PayMerchantOptionVO(
        Long id,
        String merchantCode,
        String merchantName,
        String channelType,
        Boolean isDefault
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
