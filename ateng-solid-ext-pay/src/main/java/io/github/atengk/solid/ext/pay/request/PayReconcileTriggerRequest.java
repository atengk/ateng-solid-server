package io.github.atengk.solid.ext.pay.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 手动触发日终对账请求参数（{@code MOCK} 商户支持可选差异注入开关用于沙箱演练）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PayReconcileTriggerRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标商户主键（允许已停用商户用于历史账单核对）
     */
    @NotNull(message = "请选择对账商户")
    private Long merchantId;

    /**
     * 对账日期（严格 yyyy-MM-dd）
     */
    @NotBlank(message = "对账日期不能为空")
    @Pattern(regexp = "^\\d{4}-\\d{2}-\\d{2}$", message = "对账日期格式须为 yyyy-MM-dd")
    private String billDate;

    /**
     * 账单类型（ALL / SUCCESS / REFUND，默认 ALL）
     */
    @Size(max = 32, message = "账单类型长度不能超过 32")
    private String billType;

    /**
     * 仅 MOCK 商户有效：注入一条渠道多出成功记录（CHANNEL_ONLY）
     */
    private Boolean injectChannelOnly;

    /**
     * 仅 MOCK 商户有效：省略一笔本地成功记录（LOCAL_ONLY）
     */
    private Boolean injectDropLocal;

    /**
     * 仅 MOCK 商户有效：对首笔本地成功订单金额 +0.01（AMOUNT_MISMATCH）
     */
    private Boolean injectAmountMismatch;

    /**
     * 仅 MOCK 商户有效：对当日首笔本地非 SUCCESS 订单伪造渠道成功行（STATUS_MISMATCH）
     */
    private Boolean injectStatusMismatch;

    /**
     * 仅 MOCK 商户有效：对首笔本地成功退款金额 +0.01 或注入缺失退款行（REFUND_MISMATCH）
     */
    private Boolean injectRefundMismatch;
}
