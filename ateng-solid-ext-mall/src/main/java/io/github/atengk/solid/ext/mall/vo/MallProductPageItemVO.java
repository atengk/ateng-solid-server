package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 后台商品分页列表行视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallProductPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String spuCode;
    private String spuName;
    private String subtitle;
    private Long categoryId;
    private String categoryName;
    private String specMode;
    private String coverKey;
    private String coverUrl;
    private BigDecimal minPrice;
    private BigDecimal maxPrice;
    private Integer totalStock;
    private Integer salesCount;
    private Integer isRecommended;
    private String saleStatus;
    private Integer sort;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
