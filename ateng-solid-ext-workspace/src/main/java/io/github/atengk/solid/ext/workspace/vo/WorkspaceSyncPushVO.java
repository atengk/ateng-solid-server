package io.github.atengk.solid.ext.workspace.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 批量推送（{@code POST /admin/ext/workspace/sync/push}）响应视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceSyncPushVO {

    /**
     * 本次推送事务提交后当前用户在服务端的最新单调同步游标
     */
    private Long latestCursor;

    /**
     * 与请求 {@code items} 一一对应的条目级仲裁结果集合（永不为 {@code null}）
     */
    @Builder.Default
    private List<WorkspaceSyncPushItemResultVO> results = Collections.emptyList();
}
