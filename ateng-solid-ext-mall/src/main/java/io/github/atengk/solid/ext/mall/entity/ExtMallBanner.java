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
 * 商城首页轮播配置实体（映射 {@code ext_mall_banner}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_mall_banner")
public class ExtMallBanner extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 轮播标题
     */
    private String title;

    /**
     * 图片相对对象键或 HTTPS 外链
     */
    private String imageUrl;

    /**
     * 站内白名单跳转类型（PRODUCT / CATEGORY / NONE）
     */
    private String linkType;

    /**
     * 跳转目标ID（SPU 或分类雪花ID字符串）
     */
    private String linkTarget;

    /**
     * 排序号（升序）
     */
    private Integer sort;

    /**
     * 状态（0启用 1停用）
     */
    private Integer status;
}
