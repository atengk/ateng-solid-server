package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 商城订单明细不可变快照视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long spuId;
    private Long skuId;
    private String spuName;
    private String specLabel;
    private String imageKey;
    private String imageUrl;
    private BigDecimal unitPrice;
    private Integer qty;
    private BigDecimal subtotal;
}
