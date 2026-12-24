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
 * 商城商品 SPU 主表实体（映射 {@code ext_mall_spu}，详情图文仅存纯结构化块 JSON）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_mall_spu")
public class ExtMallSpu extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 商品编码（租户内未删唯一，留空生成 SPU + 雪花ID）
     */
    private String spuCode;

    /**
     * 商品名称
     */
    private String spuName;

    /**
     * 商品副标题或卖点
     */
    private String subtitle;

    /**
     * 所属分类ID（一级或二级）
     */
    private Long categoryId;

    /**
     * 规格模式（SINGLE / MULTI）
     */
    private String specMode;

    /**
     * 多规格维度定义 JSON（单规格为 []）
     */
    private String specSchemaJson;

    /**
     * 主封面图相对对象键或 HTTPS 外链
     */
    private String coverUrl;

    /**
     * 轮播图数组 JSON（仅存对象键或 HTTPS 外链）
     */
    private String sliderImagesJson;

    /**
     * 纯结构化详情图文块 JSON（严禁存储 HTML）
     */
    private String detailBlocksJson;

    /**
     * 启用 SKU 最低售价快照（元）
     */
    private BigDecimal minPrice;

    /**
     * 启用 SKU 最高售价快照（元）
     */
    private BigDecimal maxPrice;

    /**
     * 净销量展示快照（支付累加、退款扣减，下限 0）
     */
    private Integer salesCount;

    /**
     * 是否首页推荐（0否 1是）
     */
    private Integer isRecommended;

    /**
     * 上架状态（DRAFT / ON_SALE / OFF_SALE）
     */
    private String saleStatus;

    /**
     * 排序号（升序）
     */
    private Integer sort;
}
