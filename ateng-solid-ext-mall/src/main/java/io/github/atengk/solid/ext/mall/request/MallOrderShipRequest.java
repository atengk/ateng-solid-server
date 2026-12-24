package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台订单发货与已发货态修正物流信息请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderShipRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 物流公司名称
     */
    @NotBlank(message = "物流公司不能为空")
    @Size(max = 64, message = "物流公司长度不能超过 64")
    private String shipCompany;

    /**
     * 物流运单号
     */
    @NotBlank(message = "物流运单号不能为空")
    @Size(max = 64, message = "物流运单号长度不能超过 64")
    private String shipNo;
}
