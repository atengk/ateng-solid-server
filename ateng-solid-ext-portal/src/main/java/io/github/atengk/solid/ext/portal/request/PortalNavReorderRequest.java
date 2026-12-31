package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 管理端批量调整导航排序请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalNavReorderRequest {

    /**
     * 导航排序项列表
     */
    @Valid
    @NotEmpty(message = "排序列表不能为空")
    private List<ReorderItem> items;

    /**
     * 单条导航排序更新项。
     */
    @Getter
    @Setter
    public static class ReorderItem {

        /**
         * 导航节点主键
         */
        @NotNull(message = "导航主键不能为空")
        private Long id;

        /**
         * 新排序号（升序）
         */
        @NotNull(message = "排序号不能为空")
        private Integer sort;
    }
}
