package io.github.atengk.solid.ext.mall.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 后台首页轮播分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MallBannerPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 轮播标题模糊匹配
     */
    @Size(max = 120, message = "轮播标题长度不能超过 120")
    private String title;

    /**
     * 跳转类型筛选（PRODUCT / CATEGORY / NONE）
     */
    @Size(max = 32, message = "跳转类型长度不能超过 32")
    private String linkType;

    /**
     * 状态筛选（0启用 1停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;
}
