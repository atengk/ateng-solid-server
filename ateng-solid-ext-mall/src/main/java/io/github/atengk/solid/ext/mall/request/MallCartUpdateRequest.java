package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端购物车修改数量、勾选状态或批量全选请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallCartUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 单条更新时指定的 SKU 主键
     */
    private Long skuId;

    /**
     * 单条更新目标数量（1~99）
     */
    @Min(value = 1, message = "购买数量至少为 1")
    private Integer qty;

    /**
     * 单条更新勾选状态（0否 1是）
     */
    @Min(value = 0, message = "勾选状态只能为 0 或 1")
    @Max(value = 1, message = "勾选状态只能为 0 或 1")
    private Integer selected;

    /**
     * 批量全选/取消全选标记（非空时忽略单条字段并跳过失效 SKU）
     */
    private Boolean selectAll;
}
