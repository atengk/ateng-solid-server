package io.github.atengk.solid.ext.mall.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 商城两级商品分类实体（映射 {@code ext_mall_category}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_mall_category")
public class ExtMallCategory extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 父分类ID（0为一级分类，最多两级）
     */
    private Long parentId;

    /**
     * 分类名称
     */
    private String categoryName;

    /**
     * 图标相对对象键或 HTTPS 外链
     */
    private String iconUrl;

    /**
     * 排序号（升序）
     */
    private Integer sort;

    /**
     * 状态（0启用 1停用）
     */
    private Integer status;
}
