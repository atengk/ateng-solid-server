package io.github.atengk.solid.ext.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.mall.entity.ExtMallSku;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 商城商品规格 SKU Mapper（提供标准 ANSI 原子库存扣减/回补与净已售增减操作）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
public interface ExtMallSkuMapper extends BaseMapper<ExtMallSku> {

    /**
     * 下单时原子条件扣减可售库存（防超卖）。
     *
     * @param tenantId 所属租户主键
     * @param skuId    规格 SKU 主键
     * @param qty      扣减数量
     * @return 受影响行数（为 0 表示库存不足或规格不可售）
     */
    @Update("""
            UPDATE ext_mall_sku
            SET stock = stock - #{qty}
            WHERE tenant_id = #{tenantId} AND id = #{skuId}
              AND status = 0 AND deleted = 0 AND stock >= #{qty}
            """)
    int deductStockAtomically(@Param("tenantId") Long tenantId,
                              @Param("skuId") Long skuId,
                              @Param("qty") int qty);

    /**
     * 取消、超时关单或仅退款成功后原子回补可售库存。
     *
     * @param tenantId 所属租户主键
     * @param skuId    规格 SKU 主键
     * @param qty      回补数量
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_mall_sku
            SET stock = stock + #{qty}
            WHERE tenant_id = #{tenantId} AND id = #{skuId}
            """)
    int restoreStockAtomically(@Param("tenantId") Long tenantId,
                               @Param("skuId") Long skuId,
                               @Param("qty") int qty);

    /**
     * 支付成功后原子累加规格净已售数。
     *
     * @param tenantId 所属租户主键
     * @param skuId    规格 SKU 主键
     * @param qty      增加数量
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_mall_sku
            SET sold_count = sold_count + #{qty}
            WHERE tenant_id = #{tenantId} AND id = #{skuId}
            """)
    int incrementSoldCount(@Param("tenantId") Long tenantId,
                           @Param("skuId") Long skuId,
                           @Param("qty") int qty);

    /**
     * 售后退款成功后安全扣减规格净已售数（下限保护为 0）。
     *
     * @param tenantId 所属租户主键
     * @param skuId    规格 SKU 主键
     * @param qty      扣减数量
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_mall_sku
            SET sold_count = CASE WHEN sold_count >= #{qty} THEN sold_count - #{qty} ELSE 0 END
            WHERE tenant_id = #{tenantId} AND id = #{skuId}
            """)
    int decrementSoldCount(@Param("tenantId") Long tenantId,
                           @Param("skuId") Long skuId,
                           @Param("qty") int qty);
}
