package io.github.atengk.solid.ext.pay.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 对账差异人工核销或忽略请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PayReconcileDiffHandleRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标处置状态（仅允许 HANDLED 或 IGNORED）
     */
    @NotBlank(message = "处置状态不能为空")
    @Size(max = 32, message = "处置状态长度不能超过 32")
    private String handleStatus;

    /**
     * 必填核销或忽略备注说明
     */
    @NotBlank(message = "请填写人工核销或忽略备注")
    @Size(max = 500, message = "备注长度不能超过 500")
    private String handleRemark;
}
