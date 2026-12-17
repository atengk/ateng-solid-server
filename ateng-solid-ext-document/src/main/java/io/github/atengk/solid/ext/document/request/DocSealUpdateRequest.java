package io.github.atengk.solid.ext.document.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 视觉印章基础信息与默认盖章尺寸更新请求。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocSealUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 印章名称
     */
    @NotBlank(message = "印章名称不能为空")
    @Size(max = 120, message = "印章名称长度不能超过 120")
    private String sealName;

    /**
     * PDF 默认盖章宽度（单位：pt，范围 10.00 ~ 800.00）
     */
    @DecimalMin(value = "10.00", message = "默认盖章宽度不能小于 10pt")
    @DecimalMax(value = "800.00", message = "默认盖章宽度不能超过 800pt")
    private BigDecimal defaultWidthPt;

    /**
     * PDF 默认盖章高度（单位：pt，范围 10.00 ~ 800.00）
     */
    @DecimalMin(value = "10.00", message = "默认盖章高度不能小于 10pt")
    @DecimalMax(value = "800.00", message = "默认盖章高度不能超过 800pt")
    private BigDecimal defaultHeightPt;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;

    /**
     * 可选乐观锁版本号
     */
    private Integer version;
}
