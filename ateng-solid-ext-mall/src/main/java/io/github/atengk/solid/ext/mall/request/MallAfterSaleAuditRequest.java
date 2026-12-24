package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台售后申请审核请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallAfterSaleAuditRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 是否同意售后申请（true 同意 / false 驳回）
     */
    @NotNull(message = "审核结论不能为空")
    private Boolean approved;

    /**
     * 审核意见或驳回原因
     */
    @Size(max = 500, message = "审核意见长度不能超过 500")
    private String auditRemark;

    /**
     * 商家退货收件地址与寄回说明（仅退货退款同意时生效）
     */
    @Size(max = 500, message = "退货说明长度不能超过 500")
    private String returnInstructions;
}
