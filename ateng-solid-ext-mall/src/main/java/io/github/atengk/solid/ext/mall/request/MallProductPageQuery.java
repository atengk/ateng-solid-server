package io.github.atengk.solid.ext.mall.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 后台商品分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MallProductPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 关键词（商品名称或编码模糊匹配）
     */
    @Size(max = 100, message = "搜索关键词长度不能超过 100")
    private String keyword;

    /**
     * 分类 ID（传入一级分类时自动展开包含其二级子分类）
     */
    private Long categoryId;

    /**
     * 上架状态（DRAFT / ON_SALE / OFF_SALE）
     */
    @Size(max = 16, message = "上架状态长度不能超过 16")
    private String saleStatus;

    /**
     * 是否首页推荐（0否 1是）
     */
    @Min(value = 0, message = "推荐标记只能为 0 或 1")
    @Max(value = 1, message = "推荐标记只能为 0 或 1")
    private Integer isRecommended;
}
