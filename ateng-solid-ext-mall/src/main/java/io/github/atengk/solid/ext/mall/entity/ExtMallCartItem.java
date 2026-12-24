package io.github.atengk.solid.ext.mall.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 商城会员购物车实体（映射无软删物理表 {@code ext_mall_cart_item}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_mall_cart_item")
public class ExtMallCartItem extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 会员主键ID（ext_member_user.id）
     */
    private Long memberId;

    /**
     * 所属 SPU 主键ID
     */
    private Long spuId;

    /**
     * 规格 SKU 主键ID
     */
    private Long skuId;

    /**
     * 加购数量（1~99）
     */
    private Integer qty;

    /**
     * 是否勾选（0否 1是）
     */
    private Integer selected;
}
