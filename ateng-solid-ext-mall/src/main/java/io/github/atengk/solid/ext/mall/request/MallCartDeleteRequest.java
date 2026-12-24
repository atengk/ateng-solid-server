package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * C 端购物车批量移除商品请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallCartDeleteRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 待移除的 SKU 主键列表
     */
    @NotEmpty(message = "待移除规格 ID 列表不能为空")
    private List<@NotNull(message = "规格 ID 不能为空") Long> skuIds;
}
