package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端非生产模拟确认支付请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderMockPayRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模拟支付备注（可选）
     */
    @Size(max = 200, message = "备注长度不能超过 200")
    private String reason;
}
