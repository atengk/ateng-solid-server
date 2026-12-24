package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * C 端购物车聚合视图对象（仅统计有效且勾选行金额与数量）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallCartVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private List<MallCartItemVO> items;
    private BigDecimal selectedAmount;
    private int selectedQty;
    private int totalQty;
    private boolean allSelected;
}
