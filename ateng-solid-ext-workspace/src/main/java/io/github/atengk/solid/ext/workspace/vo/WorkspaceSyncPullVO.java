package io.github.atengk.solid.ext.workspace.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 增量拉取（{@code POST /admin/ext/workspace/sync/pull}）响应视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceSyncPullVO {

    /**
     * 下一次增量拉取应携带的游标（无增量时保持请求传入游标，有增量时为本批最后一条的 {@code syncSeq}）
     */
    private Long nextCursor;

    /**
     * 当前用户在服务端已分配的最新游标水位线（从未写入时为 {@code 0}）
     */
    private Long latestCursor;

    /**
     * 是否仍有更多未拉取的增量变更
     */
    private Boolean hasMore;

    /**
     * 按 {@code syncSeq} 严格升序归并的增量变更及删除墓碑集合（永不为 {@code null}）
     */
    @Builder.Default
    private List<WorkspaceSyncChangeVO> changes = Collections.emptyList();
}
