package io.github.atengk.solid.ext.workspace.vo;

import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 全局聚合检索单分类命中分组视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceSearchGroupVO {

    /**
     * 业务检索类别标识（如 {@code COLLEAGUE} / {@code NOTICE} / {@code WORKFLOW} / {@code FILE} / {@code DOCUMENT} / {@code WORKSPACE}）
     */
    private String category;

    /**
     * 分组展示排序权重（数值越小越靠前）
     */
    private Integer order;

    /**
     * 本分类下的命中条目列表（永不为 {@code null}，条数不超过请求夹逼后的单类 {@code limit}）
     */
    @Builder.Default
    private List<SolidGlobalSearchHit> hits = Collections.emptyList();
}
