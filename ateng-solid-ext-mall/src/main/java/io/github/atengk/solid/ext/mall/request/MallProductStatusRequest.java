package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台商品上下架状态切换请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallProductStatusRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标上架状态（DRAFT / ON_SALE / OFF_SALE）
     */
    @NotBlank(message = "上架状态不能为空")
    private String saleStatus;
}
