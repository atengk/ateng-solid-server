package io.github.atengk.solid.ext.mall.vo;

import io.github.atengk.solid.ext.mall.request.MallSpecValueDTO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 后台商品规格 SKU 视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallSkuVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long spuId;
    private String skuCode;
    private String specLabel;
    private List<MallSpecValueDTO> specValues;
    private BigDecimal price;
    private BigDecimal marketPrice;
    private Integer stock;
    private Integer soldCount;
    private String imageKey;
    private String imageUrl;
    private Integer status;
}
