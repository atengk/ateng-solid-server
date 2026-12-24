package io.github.atengk.solid.ext.mall.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * C 端本人订单分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MallOrderPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 可选订单主状态筛选（PENDING_PAY / PENDING_SHIP / SHIPPED / COMPLETED / CLOSED）
     */
    @Size(max = 24, message = "订单状态长度不能超过 24")
    private String status;
}
