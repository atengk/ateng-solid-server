package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 门户首页结构化区块批量排序请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalBlockReorderRequest {

    /**
     * 排序变更项列表
     */
    @Valid
    @NotEmpty(message = "排序列表不能为空")
    private List<SortItem> items;

    /**
     * 单个区块排序项。
     */
    @Getter
    @Setter
    public static class SortItem {

        /**
         * 区块主键
         */
        @NotNull(message = "区块ID不能为空")
        private Long id;

        /**
         * 新排序号（升序）
         */
        @NotNull(message = "排序号不能为空")
        private Integer sort;
    }
}
