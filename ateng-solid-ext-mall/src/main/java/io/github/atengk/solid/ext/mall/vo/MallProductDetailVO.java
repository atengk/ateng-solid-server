package io.github.atengk.solid.ext.mall.vo;

import io.github.atengk.solid.ext.mall.request.MallSpecGroupDTO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 后台商品 SPU 与全量 SKU 聚合详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallProductDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String spuCode;
    private String spuName;
    private String subtitle;
    private Long categoryId;
    private String categoryName;
    private String specMode;
    private List<MallSpecGroupDTO> specSchema;
    private String coverKey;
    private String coverUrl;
    private List<String> sliderImageKeys;
    private List<String> sliderImages;
    private List<MallDetailBlockVO> detailBlocks;
    private BigDecimal minPrice;
    private BigDecimal maxPrice;
    private Integer salesCount;
    private Integer isRecommended;
    private String saleStatus;
    private Integer sort;
    private List<MallSkuVO> skus;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
