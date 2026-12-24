package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * C 端发起整单售后申请请求参数（私有凭证最多 6 张，须命中本人私有路径前缀或合法 HTTPS 外链）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
public class MallAfterSaleApplyRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 关联商城订单号
     */
    @NotBlank(message = "订单号不能为空")
    @Size(max = 64, message = "订单号长度不能超过 64")
    private String orderNo;

    /**
     * 售后类型（REFUND_ONLY / RETURN_REFUND）
     */
    @NotBlank(message = "售后类型不能为空")
    private String afterSaleType;

    /**
     * 申请原因
     */
    @NotBlank(message = "申请原因不能为空")
    @Size(max = 255, message = "申请原因长度不能超过 255")
    private String reason;

    /**
     * 补充说明
     */
    @Size(max = 500, message = "补充说明长度不能超过 500")
    private String description;

    /**
     * 私有凭证相对对象键列表（最多 6 张，严禁提交临时预签名 URL）
     */
    private List<String> evidenceKeys;
}
