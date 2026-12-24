package io.github.atengk.solid.ext.mall.vo;

import io.github.atengk.solid.ext.mall.request.MallSpecGroupDTO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * C 端公开商品详情视图对象（含结构化详情图文块与启用态 SKU 实时库存）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallPublicProductDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String spuCode;
    private String spuName;
    private String subtitle;
    private Long categoryId;
    private String specMode;
    private List<MallSpecGroupDTO> specSchema;
    private String coverUrl;
    private List<String> sliderImages;
    private List<MallDetailBlockVO> detailBlocks;
    private BigDecimal minPrice;
    private BigDecimal maxPrice;
    private Integer totalStock;
    private Integer salesCount;
    private List<MallPublicSkuVO> skus;
}
