package io.github.atengk.solid.ext.workspace.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.solid.ext.workspace.entity.ExtWsNote;
import io.github.atengk.solid.ext.workspace.entity.ExtWsSnippet;
import io.github.atengk.solid.ext.workspace.entity.ExtWsTodo;
import io.github.atengk.solid.ext.workspace.enums.WorkspaceEntityType;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceNotePayloadVO;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSnippetPayloadVO;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSyncChangeVO;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceTodoPayloadVO;

/**
 * 工作空间实体与增量同步快照视图转换器：统一将持久层活跃行与删除墓碑行装配为 {@link WorkspaceSyncChangeVO}，
 * 墓碑态自动精简正文仅保留核心元信息。
 *
 * @author Ateng
 * @since 2026-12-30
 */
final class WorkspaceSyncSnapshotAssembler {

    private WorkspaceSyncSnapshotAssembler() {
    }

    /**
     * 判断持久层实体是否处于逻辑删除墓碑态（{@code deleted != null && deleted != 0L}）。
     *
     * @param deleted 逻辑删除标记值
     * @return 已删除返回 {@code true}
     */
    static boolean isDeleted(Long deleted) {
        return deleted != null && deleted != 0L;
    }

    /**
     * 将便签持久层记录转换为增量变更或远端冲突快照视图。
     *
     * @param entity       便签实体
     * @param objectMapper 标签 JSON 解析器
     * @return 便签同步快照视图
     */
    static WorkspaceSyncChangeVO toNoteChange(ExtWsNote entity, ObjectMapper objectMapper) {
        boolean deleted = isDeleted(entity.getDeleted());
        WorkspaceNotePayloadVO payload = WorkspaceNotePayloadVO.builder()
                .title(entity.getTitle())
                .content(deleted ? null : entity.getContent())
                .pinned(Integer.valueOf(1).equals(entity.getPinned()))
                .tags(WorkspaceSyncValidator.parseTags(entity.getTagsJson(), objectMapper))
                .build();
        return WorkspaceSyncChangeVO.builder()
                .entityType(WorkspaceEntityType.NOTE.getCode())
                .id(entity.getId())
                .clientUid(entity.getClientUid())
                .version(entity.getVersion())
                .syncSeq(entity.getSyncSeq())
                .deleted(deleted)
                .deletedAt(deleted ? entity.getDeletedAt() : null)
                .clientUpdatedAt(entity.getClientUpdatedAt())
                .updatedAt(entity.getUpdateTime())
                .note(payload)
                .build();
    }

    /**
     * 将待办持久层记录转换为增量变更或远端快照视图。
     *
     * @param entity 待办实体
     * @return 待办同步快照视图
     */
    static WorkspaceSyncChangeVO toTodoChange(ExtWsTodo entity) {
        boolean deleted = isDeleted(entity.getDeleted());
        WorkspaceTodoPayloadVO payload = WorkspaceTodoPayloadVO.builder()
                .title(entity.getTitle())
                .description(deleted ? null : entity.getDescription())
                .status(entity.getStatus())
                .priority(entity.getPriority())
                .dueTime(deleted ? null : entity.getDueTime())
                .sortOrder(entity.getSortOrder())
                .completedTime(deleted ? null : entity.getCompletedTime())
                .build();
        return WorkspaceSyncChangeVO.builder()
                .entityType(WorkspaceEntityType.TODO.getCode())
                .id(entity.getId())
                .clientUid(entity.getClientUid())
                .version(entity.getVersion())
                .syncSeq(entity.getSyncSeq())
                .deleted(deleted)
                .deletedAt(deleted ? entity.getDeletedAt() : null)
                .clientUpdatedAt(entity.getClientUpdatedAt())
                .updatedAt(entity.getUpdateTime())
                .todo(payload)
                .build();
    }

    /**
     * 将文本片段持久层记录转换为增量变更或远端快照视图。
     *
     * @param entity 文本片段实体
     * @return 文本片段同步快照视图
     */
    static WorkspaceSyncChangeVO toSnippetChange(ExtWsSnippet entity) {
        boolean deleted = isDeleted(entity.getDeleted());
        WorkspaceSnippetPayloadVO payload = WorkspaceSnippetPayloadVO.builder()
                .title(entity.getTitle())
                .shortcut(entity.getShortcut())
                .category(entity.getCategory())
                .content(deleted ? null : entity.getContent())
                .useCount(entity.getUseCount())
                .build();
        return WorkspaceSyncChangeVO.builder()
                .entityType(WorkspaceEntityType.SNIPPET.getCode())
                .id(entity.getId())
                .clientUid(entity.getClientUid())
                .version(entity.getVersion())
                .syncSeq(entity.getSyncSeq())
                .deleted(deleted)
                .deletedAt(deleted ? entity.getDeletedAt() : null)
                .clientUpdatedAt(entity.getClientUpdatedAt())
                .updatedAt(entity.getUpdateTime())
                .snippet(payload)
                .build();
    }
}
