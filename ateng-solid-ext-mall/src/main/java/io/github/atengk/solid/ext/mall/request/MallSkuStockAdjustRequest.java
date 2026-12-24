package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台 SKU 快捷调整库存请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallSkuStockAdjustRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 调整模式（SET 覆盖 / INCREASE 增加 / DECREASE 扣减）
     */
    @NotBlank(message = "调库存模式不能为空")
    private String mode;

    /**
     * 目标数量或增减数量（SET 支持 0；INCREASE/DECREASE 须大于 0）
     */
    @NotNull(message = "库存数量不能为空")
    @Min(value = 0, message = "库存数量不能小于 0")
    private Integer quantity;
}
