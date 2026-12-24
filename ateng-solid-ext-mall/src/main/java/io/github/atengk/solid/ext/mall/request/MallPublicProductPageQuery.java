package io.github.atengk.solid.ext.mall.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * C 端公开商品分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MallPublicProductPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 搜索关键词（匹配商品名称或副标题）
     */
    @Size(max = 100, message = "搜索关键词长度不能超过 100")
    private String keyword;

    /**
     * 分类 ID（一级分类自动展开其启用二级子分类）
     */
    private Long categoryId;

    /**
     * 排序模式（DEFAULT / SALES_DESC / PRICE_ASC / PRICE_DESC）
     */
    @Size(max = 16, message = "排序模式长度不能超过 16")
    private String sort;
}
