package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端结算预览请求参数（支持 {@code CART} 与 {@code DIRECT_BUY} 双源，严禁前端传价）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderPreviewRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 结算来源（CART / DIRECT_BUY）
     */
    @NotBlank(message = "结算来源不能为空")
    private String source;

    /**
     * 直购模式 SKU 主键（DIRECT_BUY 必填）
     */
    private Long skuId;

    /**
     * 直购模式购买数量（DIRECT_BUY 必填）
     */
    private Integer qty;
}
