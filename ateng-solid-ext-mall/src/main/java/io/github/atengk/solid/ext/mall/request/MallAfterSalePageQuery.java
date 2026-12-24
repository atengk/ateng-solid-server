package io.github.atengk.solid.ext.mall.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * C 端本人售后分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MallAfterSalePageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 售后状态筛选
     */
    @Size(max = 24, message = "售后状态长度不能超过 24")
    private String status;

    /**
     * 售后类型筛选（REFUND_ONLY / RETURN_REFUND）
     */
    @Size(max = 24, message = "售后类型长度不能超过 24")
    private String afterSaleType;
}
