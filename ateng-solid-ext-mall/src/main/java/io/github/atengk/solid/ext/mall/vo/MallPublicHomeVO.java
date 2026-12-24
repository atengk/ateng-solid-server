package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * C 端公开首页聚合视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallPublicHomeVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private List<MallPublicBannerVO> banners;
    private List<MallPublicCategoryTreeVO> featuredCategories;
    private List<MallPublicProductCardVO> recommendedProducts;
}
