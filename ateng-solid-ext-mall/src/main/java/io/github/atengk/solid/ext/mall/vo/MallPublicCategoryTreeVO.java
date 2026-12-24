package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * C 端公开两级商品分类树节点视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallPublicCategoryTreeVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long parentId;
    private String categoryName;
    private String iconUrl;
    private Integer sort;

    @Builder.Default
    private List<MallPublicCategoryTreeVO> children = new ArrayList<>();
}
