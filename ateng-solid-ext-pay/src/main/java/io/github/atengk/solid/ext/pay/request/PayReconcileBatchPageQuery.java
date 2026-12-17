package io.github.atengk.solid.ext.pay.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 日终对账批次分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class PayReconcileBatchPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    @Size(max = 64, message = "对账批次号长度不能超过 64")
    private String batchNo;

    private Long merchantId;

    @Size(max = 32, message = "渠道类型长度不能超过 32")
    private String channelType;

    @Size(max = 10, message = "账单日期格式须为 yyyy-MM-dd")
    private String billDate;

    @Size(max = 32, message = "账单类型长度不能超过 32")
    private String billType;

    @Size(max = 32, message = "来源方式长度不能超过 32")
    private String sourceMode;

    @Size(max = 32, message = "批次状态长度不能超过 32")
    private String status;

    /**
     * 仅筛选最新批次（true 时过滤 is_latest=1）
     */
    private Boolean latestOnly;
}
