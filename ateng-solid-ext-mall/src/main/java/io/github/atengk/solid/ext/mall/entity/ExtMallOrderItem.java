package io.github.atengk.solid.ext.mall.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;

/**
 * 商城订单明细不可变快照实体（映射无软删物理表 {@code ext_mall_order_item}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_mall_order_item")
public class ExtMallOrderItem extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 所属订单主键ID
     */
    private Long orderId;

    /**
     * 所属订单号快照
     */
    private String orderNo;

    /**
     * 商品 SPU 主键快照
     */
    private Long spuId;

    /**
     * 规格 SKU 主键快照
     */
    private Long skuId;

    /**
     * 下单时商品标题快照
     */
    private String spuName;

    /**
     * 下单时规格文案快照
     */
    private String specLabel;

    /**
     * 下单时主图相对对象键或 HTTPS 外链快照
     */
    private String imageUrl;

    /**
     * 下单时单价快照（元）
     */
    private BigDecimal unitPrice;

    /**
     * 购买数量
     */
    private Integer qty;

    /**
     * 小计金额快照（元）
     */
    private BigDecimal subtotal;
}
