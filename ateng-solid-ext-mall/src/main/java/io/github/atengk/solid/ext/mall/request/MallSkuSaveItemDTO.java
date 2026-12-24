package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 后台商品聚合提交中的单个 SKU 保存项 DTO（编辑时传入 {@code id} 将严格保留历史库存与销量）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
public class MallSkuSaveItemDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 既有 SKU 主键（编辑保留历史库存与销量时传入，新增留空）
     */
    private Long id;

    /**
     * SKU 编码（留空自动生成 SKU + 雪花 ID）
     */
    @Size(max = 64, message = "SKU 编码长度不能超过 64")
    private String skuCode;

    /**
     * 规格展示文案（单规格固定忽略并存为“默认规格”）
     */
    @Size(max = 160, message = "规格展示文案长度不能超过 160")
    private String specLabel;

    /**
     * 多规格键值数组
     */
    private List<MallSpecValueDTO> specValues;

    /**
     * 销售单价（元）
     */
    @NotNull(message = "SKU 销售单价不能为空")
    @DecimalMin(value = "0.00", message = "SKU 销售单价不能小于 0")
    private BigDecimal price;

    /**
     * 划线参考价（元）
     */
    @DecimalMin(value = "0.00", message = "划线价不能小于 0")
    private BigDecimal marketPrice;

    /**
     * 初始库存（仅新建 SKU 生效，编辑既有 SKU 时强制保留历史库存）
     */
    @Min(value = 0, message = "库存数量不能小于 0")
    private Integer stock;

    /**
     * SKU 专属图片相对对象键或合法 HTTPS 外链
     */
    @Size(max = 512, message = "SKU 图片引用长度不能超过 512")
    private String imageUrl;

    /**
     * 状态（0启用 1停用，默认 0）
     */
    @Min(value = 0, message = "SKU 状态只能为 0 或 1")
    @Max(value = 1, message = "SKU 状态只能为 0 或 1")
    private Integer status;
}
