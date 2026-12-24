package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端购物车加入商品请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallCartAddRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 规格 SKU 主键
     */
    @NotNull(message = "规格 ID 不能为空")
    private Long skuId;

    /**
     * 加入数量
     */
    @NotNull(message = "购买数量不能为空")
    @Min(value = 1, message = "购买数量至少为 1")
    private Integer qty;
}
