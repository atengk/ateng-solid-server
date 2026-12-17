package io.github.atengk.solid.ext.pay.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 支付商户启停状态切换请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PayMerchantStatusUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标是否启用（true 启用，false 停用）
     */
    @NotNull(message = "enabled 不能为空")
    private Boolean enabled;
}
