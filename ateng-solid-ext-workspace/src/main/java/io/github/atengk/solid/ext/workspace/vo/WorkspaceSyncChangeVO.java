package io.github.atengk.solid.ext.workspace.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 个人效率工作空间单条增量变更或远端最新快照视图，显式透出删除墓碑状态（{@code deleted} 与 {@code deletedAt}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceSyncChangeVO {

    /**
     * 实体类型（{@code NOTE} / {@code TODO} / {@code SNIPPET}）
     */
    private String entityType;

    /**
     * 服务端 64 位雪花主键
     */
    private Long id;

    /**
     * 客户端离线幂等键
     */
    private String clientUid;

    /**
     * 服务端当前乐观锁版本号
     */
    private Integer version;

    /**
     * 用户级全局单调同步游标序号
     */
    private Long syncSeq;

    /**
     * 是否为已删除墓碑记录（{@code true} 表示其他设备须清理本地副本）
     */
    private Boolean deleted;

    /**
     * 逻辑删除墓碑时间（活跃态为 {@code null}）
     */
    private LocalDateTime deletedAt;

    /**
     * 客户端最近修改时间
     */
    private LocalDateTime clientUpdatedAt;

    /**
     * 服务端最近更新时间
     */
    private LocalDateTime updatedAt;

    /**
     * 便签载荷（仅当 {@code entityType == NOTE} 时非空）
     */
    private WorkspaceNotePayloadVO note;

    /**
     * 待办载荷（仅当 {@code entityType == TODO} 时非空）
     */
    private WorkspaceTodoPayloadVO todo;

    /**
     * 文本片段载荷（仅当 {@code entityType == SNIPPET} 时非空）
     */
    private WorkspaceSnippetPayloadVO snippet;
}
