package io.github.atengk.solid.ext.mall.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;

/**
 * 商城商品规格 SKU 实体（映射 {@code ext_mall_sku}，下单直接原子扣减 {@code stock}，无冗余冻结列）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_mall_sku")
public class ExtMallSku extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 所属 SPU 主键ID
     */
    private Long spuId;

    /**
     * SKU 编码（租户内未删唯一，留空生成 SKU + 雪花ID）
     */
    private String skuCode;

    /**
     * 规格拼接展示文案（单规格为“默认规格”）
     */
    private String specLabel;

    /**
     * 规格键值数组 JSON（单规格为 []）
     */
    private String specValuesJson;

    /**
     * 销售单价（元）
     */
    private BigDecimal price;

    /**
     * 划线参考价（元）
     */
    private BigDecimal marketPrice;

    /**
     * 可售原子扣减库存
     */
    private Integer stock;

    /**
     * 净已售计数（支付累加、退款扣减，下限 0）
     */
    private Integer soldCount;

    /**
     * SKU 专属图相对对象键或 HTTPS 外链
     */
    private String imageUrl;

    /**
     * 状态（0启用 1停用）
     */
    private Integer status;
}
