package io.github.atengk.solid.ext.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 商城商品 SPU Mapper（提供标准 ANSI 净销量原子增减操作）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
public interface ExtMallSpuMapper extends BaseMapper<ExtMallSpu> {

    /**
     * 支付成功后原子累加商品净销量。
     *
     * @param tenantId 所属租户主键
     * @param spuId    商品 SPU 主键
     * @param qty      增加数量
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_mall_spu
            SET sales_count = sales_count + #{qty}
            WHERE tenant_id = #{tenantId} AND id = #{spuId}
            """)
    int incrementSalesCount(@Param("tenantId") Long tenantId,
                            @Param("spuId") Long spuId,
                            @Param("qty") int qty);

    /**
     * 售后退款成功后安全扣减商品净销量（下限保护为 0）。
     *
     * @param tenantId 所属租户主键
     * @param spuId    商品 SPU 主键
     * @param qty      扣减数量
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_mall_spu
            SET sales_count = CASE WHEN sales_count >= #{qty} THEN sales_count - #{qty} ELSE 0 END
            WHERE tenant_id = #{tenantId} AND id = #{spuId}
            """)
    int decrementSalesCount(@Param("tenantId") Long tenantId,
                            @Param("spuId") Long spuId,
                            @Param("qty") int qty);
}
