package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * C 端购物车行明细视图对象（含实时失效标记 {@code invalid}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallCartItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long spuId;
    private Long skuId;
    private String spuName;
    private String specLabel;
    private String imageUrl;
    private BigDecimal price;
    private BigDecimal marketPrice;
    private Integer stock;
    private Integer qty;
    private Integer selected;
    private BigDecimal subtotal;
    private boolean invalid;
    private String invalidReason;
}
