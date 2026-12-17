package io.github.atengk.solid.ext.pay.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 管理端手动关单请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PayOrderCloseRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 关单原因说明（可空）
     */
    @Size(max = 256, message = "关单原因长度不能超过 256")
    private String reason;
}
