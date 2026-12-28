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
 * C 端结算预览视图对象（含实时金额与当前支付/模拟支付能力位）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderPreviewVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String source;
    private List<MallOrderItemVO> items;
    private BigDecimal goodsAmount;
    private BigDecimal freightAmount;
    private BigDecimal payAmount;
    private int totalQty;
    private boolean payAvailable;
    private boolean mockPayEnabled;
    @Builder.Default
    private List<String> availablePayChannels = List.of();
}
