package io.github.atengk.solid.ext.workspace.request;

import lombok.Data;

/**
 * 个人效率工作空间增量拉取（{@code POST /admin/ext/workspace/sync/pull}）请求体。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class WorkspaceSyncPullRequest {

    /**
     * 客户端已消费的最新个人同步游标序号（默认 {@code 0}，负值抛 {@code 130006}）
     */
    private Long cursor;

    /**
     * 单批期望拉取的最大变更条数（默认 {@code 100}，上限夹逼至 {@code 200}，非正值抛 {@code 130006}）
     */
    private Integer limit;
}
