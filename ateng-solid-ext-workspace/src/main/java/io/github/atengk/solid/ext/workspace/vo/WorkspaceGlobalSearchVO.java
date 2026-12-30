package io.github.atengk.solid.ext.workspace.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 桌面命令面板（Spotlight）多源并发全局聚合检索响应视图（{@code GET /admin/ext/workspace/search}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceGlobalSearchVO {

    /**
     * 已规范化去空白的检索关键词
     */
    private String keyword;

    /**
     * 所有返回分组的累计命中总条数
     */
    private Integer totalHits;

    /**
     * 按 {@code order} 升序排列的非空命中分组集合（无命中时为空数组）
     */
    @Builder.Default
    private List<WorkspaceSearchGroupVO> groups = Collections.emptyList();

    /**
     * 本次检索中因单源超时（默认 1500ms）或执行异常而降级跳过的分类集合（全部正常时为空数组）
     */
    @Builder.Default
    private List<String> degradedCategories = Collections.emptyList();
}
