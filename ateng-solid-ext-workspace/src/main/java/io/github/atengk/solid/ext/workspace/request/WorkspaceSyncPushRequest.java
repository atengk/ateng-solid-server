package io.github.atengk.solid.ext.workspace.request;

import lombok.Data;

import java.util.List;

/**
 * 个人效率工作空间批量推送（{@code POST /admin/ext/workspace/sync/push}）请求体。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class WorkspaceSyncPushRequest {

    /**
     * 本批待推送的变更条目集合（为空返回空结果集，超过 {@code maxPushBatchSize} 抛 {@code 130002}）
     */
    private List<WorkspaceSyncPushItemRequest> items;
}
