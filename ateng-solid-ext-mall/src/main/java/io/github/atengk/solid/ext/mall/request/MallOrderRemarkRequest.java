package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台更新订单商家备注请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderRemarkRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 商家内部备注（可为空表示清空）
     */
    @Size(max = 500, message = "商家备注长度不能超过 500")
    private String merchantRemark;
}
