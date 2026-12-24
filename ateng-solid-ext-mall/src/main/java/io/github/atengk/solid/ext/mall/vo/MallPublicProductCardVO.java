package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * C 端公开商品卡片视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallPublicProductCardVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String spuCode;
    private String spuName;
    private String subtitle;
    private Long categoryId;
    private String coverUrl;
    private BigDecimal minPrice;
    private BigDecimal maxPrice;
    private Integer salesCount;
    private Integer isRecommended;
}
