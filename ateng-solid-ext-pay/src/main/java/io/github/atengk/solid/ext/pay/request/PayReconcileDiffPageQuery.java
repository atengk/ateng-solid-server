package io.github.atengk.solid.ext.pay.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 对账差异明细分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class PayReconcileDiffPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long batchId;

    private Long merchantId;

    @Size(max = 10, message = "账单日期格式须为 yyyy-MM-dd")
    private String billDate;

    @Size(max = 32, message = "差异类型长度不能超过 32")
    private String diffType;

    @Size(max = 32, message = "处置状态长度不能超过 32")
    private String handleStatus;

    @Size(max = 64, message = "平台支付单号长度不能超过 64")
    private String payOrderNo;

    @Size(max = 64, message = "平台退款单号长度不能超过 64")
    private String refundNo;
}
