package io.github.atengk.solid.ext.workspace.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workspace.entity.ExtWsNote;
import io.github.atengk.solid.ext.workspace.entity.ExtWsSnippet;
import io.github.atengk.solid.ext.workspace.entity.ExtWsSyncCursor;
import io.github.atengk.solid.ext.workspace.entity.ExtWsTodo;
import io.github.atengk.solid.ext.workspace.enums.WorkspaceSyncAction;
import io.github.atengk.solid.ext.workspace.enums.WorkspaceSyncResultStatus;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsNoteMapper;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsSnippetMapper;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsSyncCursorMapper;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsTodoMapper;
import io.github.atengk.solid.ext.workspace.properties.SolidExtWorkspaceProperties;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPullRequest;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPushItemRequest;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPushRequest;
import io.github.atengk.solid.ext.workspace.result.ExtWorkspaceResultCode;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.NormalizedNotePayload;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.NormalizedPullQuery;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.NormalizedSnippetPayload;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.NormalizedTodoPayload;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncValidator.ValidatedPushEnvelope;
import io.github.atengk.solid.ext.workspace.support.ExtWorkspaceAccessSupport;
import io.github.atengk.solid.ext.workspace.support.ExtWorkspaceAccessSupport.WorkspaceActor;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSyncChangeVO;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSyncPullVO;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSyncPushItemResultVO;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSyncPushVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 个人效率工作空间 Local-First 双向增量同步核心服务，负责拉取归并（含显式墓碑）、用户级行锁单调游标分配、
 * 非对称冲突仲裁（便签严格版本与墓碑冲突拒写，待办/片段墓碑优先 + 时间戳 LWW）及离职物理清理。
 * <p>
 * 主流程概览：
 * <ul>
 *     <li>{@link #pull(WorkspaceSyncPullRequest)}：锁定登录主体真实归属租户 {@code ownerTenantId}，绕过
 *         {@code @TableLogic} 跨 3 张业务表按 {@code sync_seq > cursor} 拉取活跃行与墓碑行，归并排序并精确截断分页。</li>
 *     <li>{@link #push(WorkspaceSyncPushRequest)}：前置校验批大小上限并确保游标行就绪，在单事务内加用户级行锁
 *         （{@code FOR UPDATE}）逐条独立仲裁，单条冲突/过期/拒收绝不回滚同批其余合法写入。</li>
 *     <li>{@link #purgeForDeletedUsers(Long, List)}：响应 {@code UserDeletedEvent} 物理清空离职用户在 4 张表下的私有数据。</li>
 * </ul>
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class WorkspaceSyncService {

    private final ExtWsNoteMapper noteMapper;
    private final ExtWsTodoMapper todoMapper;
    private final ExtWsSnippetMapper snippetMapper;
    private final ExtWsSyncCursorMapper syncCursorMapper;
    private final SolidExtWorkspaceProperties properties;
    private final ExtWorkspaceAccessSupport accessSupport;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    // ==================== 对外同步协议入口 ====================

    /**
     * 按当前员工真实归属租户增量拉取 {@code sync_seq > cursor} 的 3 表活跃记录与删除墓碑。
     *
     * @param request 增量拉取请求（可为空，默认 {@code cursor=0, limit=defaultPullLimit}）
     * @return 按 {@code syncSeq} 升序归并的分页变更集与游标水位
     */
    public WorkspaceSyncPullVO pull(WorkspaceSyncPullRequest request) {
        // 1. 解析真实归属租户身份（彻底无视平台超管 X-Tenant-Id 观察态）并校验游标/分页上限
        WorkspaceActor actor = accessSupport.requireAuthenticatedOwner();
        NormalizedPullQuery query = WorkspaceSyncValidator.normalizePullQuery(request, properties);
        int fetchLimit = query.limit() + 1;

        // 2. 在归属租户上下文内绕过 @TableLogic 跨 3 表读取候选变更并归并截断
        return TenantContextHolder.runWithTenant(actor.ownerTenantId(), () -> {
            ExtWsSyncCursor cursorRow = syncCursorMapper.selectByOwner(actor.ownerTenantId(), actor.userId());
            long latestCursor = cursorRow != null && cursorRow.getLastSeq() != null ? cursorRow.getLastSeq() : 0L;

            List<ExtWsNote> notes = noteMapper.selectSyncChangesAfterSeq(
                    actor.ownerTenantId(), actor.userId(), query.cursor(), fetchLimit
            );
            List<ExtWsTodo> todos = todoMapper.selectSyncChangesAfterSeq(
                    actor.ownerTenantId(), actor.userId(), query.cursor(), fetchLimit
            );
            List<ExtWsSnippet> snippets = snippetMapper.selectSyncChangesAfterSeq(
                    actor.ownerTenantId(), actor.userId(), query.cursor(), fetchLimit
            );

            List<WorkspaceSyncChangeVO> merged = new ArrayList<>(notes.size() + todos.size() + snippets.size());
            for (ExtWsNote note : notes) {
                merged.add(WorkspaceSyncSnapshotAssembler.toNoteChange(note, objectMapper));
            }
            for (ExtWsTodo todo : todos) {
                merged.add(WorkspaceSyncSnapshotAssembler.toTodoChange(todo));
            }
            for (ExtWsSnippet snippet : snippets) {
                merged.add(WorkspaceSyncSnapshotAssembler.toSnippetChange(snippet));
            }
            merged.sort(Comparator.comparingLong(WorkspaceSyncChangeVO::getSyncSeq));

            boolean hasMore = merged.size() > query.limit();
            List<WorkspaceSyncChangeVO> page = hasMore
                    ? new ArrayList<>(merged.subList(0, query.limit()))
                    : merged;
            long nextCursor = page.isEmpty()
                    ? query.cursor()
                    : page.get(page.size() - 1).getSyncSeq();

            return WorkspaceSyncPullVO.builder()
                    .nextCursor(nextCursor)
                    .latestCursor(latestCursor)
                    .hasMore(hasMore)
                    .changes(page)
                    .build();
        });
    }

    /**
     * 批量推送当前员工离线变更，采用用户级行锁分配严格单调无间隙的 {@code sync_seq} 并逐条独立仲裁。
     *
     * @param request 批量推送请求体
     * @return 最新个人同步游标及与请求一一对应的条目级仲裁结果
     */
    public WorkspaceSyncPushVO push(WorkspaceSyncPushRequest request) {
        // 1. 解析真实归属租户身份并校验顶层请求体与批大小上限
        WorkspaceActor actor = accessSupport.requireAuthenticatedOwner();
        if (request == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "同步推送请求体不能为空"
            );
        }
        List<WorkspaceSyncPushItemRequest> items = request.getItems();
        if (CollectionUtils.isEmpty(items)) {
            long latestCursor = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () -> {
                ExtWsSyncCursor row = syncCursorMapper.selectByOwner(actor.ownerTenantId(), actor.userId());
                return row != null && row.getLastSeq() != null ? row.getLastSeq() : 0L;
            });
            return WorkspaceSyncPushVO.builder()
                    .latestCursor(latestCursor)
                    .results(Collections.emptyList())
                    .build();
        }
        int maxBatch = Math.max(1, properties.getMaxPushBatchSize());
        if (items.size() > maxBatch) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_BATCH_LIMIT_EXCEEDED,
                    "单次推送条目数不能超过 " + maxBatch + " 条"
            );
        }

        // 2. 在主推送事务外先幂等预建游标行，避免 PostgreSQL 事务内捕获 DuplicateKeyException 导致事务中止
        LocalDateTime now = LocalDateTime.now();
        TenantContextHolder.runWithTenant(actor.ownerTenantId(), () -> {
            ensureCursorRowExists(actor, now);
            return null;
        });

        // 3. 在单一数据库事务内加用户级行锁（FOR UPDATE）逐条仲裁并写回最新单调游标
        return TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                transactionTemplate.execute(status -> executePushInTransaction(actor, items, now))
        );
    }

    /**
     * 物理清理被删除用户在指定归属租户下的全部 4 张工作空间表数据（由 {@code UserDeletedEvent} 监听器触发）。
     *
     * @param tenantId 归属租户主键
     * @param userIds  被删除员工主键集合
     * @return 4 张表合计物理删除总行数
     */
    public int purgeForDeletedUsers(Long tenantId, List<Long> userIds) {
        if (tenantId == null || CollectionUtils.isEmpty(userIds)) {
            return 0;
        }
        List<Long> validIds = userIds.stream()
                .filter(id -> id != null && id > 0L)
                .distinct()
                .toList();
        if (validIds.isEmpty()) {
            return 0;
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            Integer total = transactionTemplate.execute(status -> {
                int notes = noteMapper.physicalDeleteByOwnerUsers(tenantId, validIds);
                int todos = todoMapper.physicalDeleteByOwnerUsers(tenantId, validIds);
                int snippets = snippetMapper.physicalDeleteByOwnerUsers(tenantId, validIds);
                int cursors = syncCursorMapper.physicalDeleteByOwnerUsers(tenantId, validIds);
                return notes + todos + snippets + cursors;
            });
            return total != null ? total : 0;
        });
    }

    // ==================== 事务内游标锁与条目级仲裁 ====================

    private WorkspaceSyncPushVO executePushInTransaction(
            WorkspaceActor actor,
            List<WorkspaceSyncPushItemRequest> items,
            LocalDateTime now
    ) {
        ExtWsSyncCursor cursorRow = syncCursorMapper.selectForUpdate(actor.ownerTenantId(), actor.userId());
        if (cursorRow == null) {
            // 极端并发下（如游标行刚被离职清理删除）在事务内补建后再锁定
            cursorRow = insertInitialCursorRow(actor, now);
            ExtWsSyncCursor locked = syncCursorMapper.selectForUpdate(actor.ownerTenantId(), actor.userId());
            if (locked != null) {
                cursorRow = locked;
            }
        }

        long initialSeq = cursorRow.getLastSeq() != null ? cursorRow.getLastSeq() : 0L;
        CursorSequence sequence = new CursorSequence(initialSeq);
        List<WorkspaceSyncPushItemResultVO> results = new ArrayList<>(items.size());

        for (WorkspaceSyncPushItemRequest item : items) {
            results.add(processSingleItem(actor, item, sequence, now));
        }

        if (sequence.current() > initialSeq) {
            syncCursorMapper.updateLastSeq(
                    cursorRow.getId(),
                    actor.ownerTenantId(),
                    actor.userId(),
                    sequence.current(),
                    actor.operatorName(),
                    now
            );
        }

        return WorkspaceSyncPushVO.builder()
                .latestCursor(sequence.current())
                .results(results)
                .build();
    }

    private WorkspaceSyncPushItemResultVO processSingleItem(
            WorkspaceActor actor,
            WorkspaceSyncPushItemRequest item,
            CursorSequence sequence,
            LocalDateTime now
    ) {
        ValidatedPushEnvelope envelope;
        try {
            envelope = WorkspaceSyncValidator.validatePushEnvelope(item);
        } catch (BusinessException ex) {
            return rejectedResult(
                    item != null ? item.getClientUid() : null,
                    item != null ? item.getEntityType() : null,
                    ex
            );
        }

        try {
            return switch (envelope.entityType()) {
                case NOTE -> handleNoteItem(actor, item, envelope, sequence, now);
                case TODO -> handleTodoItem(actor, item, envelope, sequence, now);
                case SNIPPET -> handleSnippetItem(actor, item, envelope, sequence, now);
            };
        } catch (BusinessException ex) {
            return rejectedResult(envelope.clientUid(), envelope.entityType().getCode(), ex);
        }
    }

    // ==================== 便签仲裁（严格版本 + 墓碑冲突拒写） ====================

    private WorkspaceSyncPushItemResultVO handleNoteItem(
            WorkspaceActor actor,
            WorkspaceSyncPushItemRequest item,
            ValidatedPushEnvelope envelope,
            CursorSequence sequence,
            LocalDateTime now
    ) {
        ExtWsNote existing = noteMapper.selectIncludingDeletedByOwnerAndClientUid(
                actor.ownerTenantId(), actor.userId(), envelope.clientUid()
        );

        if (envelope.action() == WorkspaceSyncAction.DELETE) {
            if (existing == null) {
                return WorkspaceSyncPushItemResultVO.builder()
                        .clientUid(envelope.clientUid())
                        .entityType(envelope.entityType().getCode())
                        .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                        .id(item.getId())
                        .serverDeleted(true)
                        .build();
            }
            // 长文本便签删除亦严格校验远端未删且 baseVersion 匹配，冲突一律拒写并回传远端快照
            if (WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted())
                    || item.getBaseVersion() == null
                    || !item.getBaseVersion().equals(existing.getVersion())) {
                return conflictNoteResult(envelope.clientUid(), existing);
            }
            int currentVersion = existing.getVersion() != null ? existing.getVersion() : 0;
            int nextVersion = currentVersion + 1;
            long nextSeq = sequence.next();
            int updated = noteMapper.logicalDeleteWithVersion(
                    existing.getId(),
                    actor.ownerTenantId(),
                    actor.userId(),
                    now,
                    envelope.clientUpdatedAt(),
                    nextSeq,
                    currentVersion,
                    nextVersion,
                    actor.operatorName(),
                    now
            );
            if (updated == 0) {
                ExtWsNote latest = noteMapper.selectIncludingDeletedByOwnerAndClientUid(
                        actor.ownerTenantId(), actor.userId(), envelope.clientUid()
                );
                return conflictNoteResult(envelope.clientUid(), latest != null ? latest : existing);
            }
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(existing.getId())
                    .version(nextVersion)
                    .syncSeq(nextSeq)
                    .serverDeleted(true)
                    .build();
        }

        // UPSERT 分支：先完成标题/正文/标签校验
        NormalizedNotePayload payload = WorkspaceSyncValidator.validateNoteUpsert(item, properties, objectMapper);

        if (existing == null) {
            long activeCount = noteMapper.countActiveByOwner(actor.ownerTenantId(), actor.userId());
            if (activeCount >= properties.getMaxNotesPerUser()) {
                throw new BusinessException(
                        ExtWorkspaceResultCode.WORKSPACE_QUOTA_EXCEEDED,
                        "个人便签数量已达上限 " + properties.getMaxNotesPerUser()
                );
            }
            long nextSeq = sequence.next();
            ExtWsNote created = new ExtWsNote();
            created.setTenantId(actor.ownerTenantId());
            created.setOwnerUserId(actor.userId());
            created.setClientUid(envelope.clientUid());
            created.setTitle(payload.title());
            created.setContent(payload.content());
            created.setPinned(payload.pinned());
            created.setTagsJson(payload.tagsJson());
            created.setClientUpdatedAt(envelope.clientUpdatedAt());
            created.setSyncSeq(nextSeq);
            created.setDeletedAt(null);
            created.setVersion(0);
            created.setDeleted(0L);
            created.setCreateBy(actor.operatorName());
            created.setCreateTime(now);
            created.setUpdateBy(actor.operatorName());
            created.setUpdateTime(now);
            noteMapper.insert(created);
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(created.getId())
                    .version(0)
                    .syncSeq(nextSeq)
                    .serverDeleted(false)
                    .build();
        }

        // 远端已是删除墓碑：禁止静默覆写或复活，返回 CONFLICT + 远端墓碑快照由客户端生成冲突副本
        if (WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted())) {
            return conflictNoteResult(envelope.clientUid(), existing);
        }

        // 离线新建超时重试幂等归并：id/baseVersion 均为空且与既有初始记录完全一致时直接回传既有记录
        if (item.getId() == null && item.getBaseVersion() == null
                && Integer.valueOf(0).equals(existing.getVersion())
                && isIdenticalNotePayload(existing, payload, envelope.clientUpdatedAt())) {
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(existing.getId())
                    .version(existing.getVersion())
                    .syncSeq(existing.getSyncSeq())
                    .serverDeleted(false)
                    .build();
        }

        // 严格校验 baseVersion == db.version，不匹配一律拒写并回传远端最新快照
        if (item.getBaseVersion() == null || !item.getBaseVersion().equals(existing.getVersion())) {
            return conflictNoteResult(envelope.clientUid(), existing);
        }

        int currentVersion = existing.getVersion() != null ? existing.getVersion() : 0;
        int nextVersion = currentVersion + 1;
        long nextSeq = sequence.next();
        int updated = noteMapper.updateActiveWithVersion(
                existing.getId(),
                actor.ownerTenantId(),
                actor.userId(),
                payload.title(),
                payload.content(),
                payload.pinned(),
                payload.tagsJson(),
                envelope.clientUpdatedAt(),
                nextSeq,
                currentVersion,
                nextVersion,
                actor.operatorName(),
                now
        );
        if (updated == 0) {
            ExtWsNote latest = noteMapper.selectIncludingDeletedByOwnerAndClientUid(
                    actor.ownerTenantId(), actor.userId(), envelope.clientUid()
            );
            return conflictNoteResult(envelope.clientUid(), latest != null ? latest : existing);
        }
        return WorkspaceSyncPushItemResultVO.builder()
                .clientUid(envelope.clientUid())
                .entityType(envelope.entityType().getCode())
                .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                .id(existing.getId())
                .version(nextVersion)
                .syncSeq(nextSeq)
                .serverDeleted(false)
                .build();
    }

    // ==================== 待办仲裁（墓碑优先 + 时间戳 LWW） ====================

    private WorkspaceSyncPushItemResultVO handleTodoItem(
            WorkspaceActor actor,
            WorkspaceSyncPushItemRequest item,
            ValidatedPushEnvelope envelope,
            CursorSequence sequence,
            LocalDateTime now
    ) {
        ExtWsTodo existing = todoMapper.selectIncludingDeletedByOwnerAndClientUid(
                actor.ownerTenantId(), actor.userId(), envelope.clientUid()
        );

        if (envelope.action() == WorkspaceSyncAction.DELETE) {
            if (existing == null) {
                return WorkspaceSyncPushItemResultVO.builder()
                        .clientUid(envelope.clientUid())
                        .entityType(envelope.entityType().getCode())
                        .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                        .id(item.getId())
                        .serverDeleted(true)
                        .build();
            }
            if (WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted())) {
                return WorkspaceSyncPushItemResultVO.builder()
                        .clientUid(envelope.clientUid())
                        .entityType(envelope.entityType().getCode())
                        .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                        .id(existing.getId())
                        .version(existing.getVersion())
                        .syncSeq(existing.getSyncSeq())
                        .serverDeleted(true)
                        .build();
            }
            int currentVersion = existing.getVersion() != null ? existing.getVersion() : 0;
            int nextVersion = currentVersion + 1;
            long nextSeq = sequence.next();
            todoMapper.logicalDeleteWithVersion(
                    existing.getId(),
                    actor.ownerTenantId(),
                    actor.userId(),
                    now,
                    envelope.clientUpdatedAt(),
                    nextSeq,
                    currentVersion,
                    nextVersion,
                    actor.operatorName(),
                    now
            );
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(existing.getId())
                    .version(nextVersion)
                    .syncSeq(nextSeq)
                    .serverDeleted(true)
                    .build();
        }

        // UPSERT 分支
        NormalizedTodoPayload payload = WorkspaceSyncValidator.validateTodoUpsert(item);

        if (existing == null) {
            long activeCount = todoMapper.countActiveByOwner(actor.ownerTenantId(), actor.userId());
            if (activeCount >= properties.getMaxTodosPerUser()) {
                throw new BusinessException(
                        ExtWorkspaceResultCode.WORKSPACE_QUOTA_EXCEEDED,
                        "个人待办数量已达上限 " + properties.getMaxTodosPerUser()
                );
            }
            long nextSeq = sequence.next();
            ExtWsTodo created = new ExtWsTodo();
            created.setTenantId(actor.ownerTenantId());
            created.setOwnerUserId(actor.userId());
            created.setClientUid(envelope.clientUid());
            created.setTitle(payload.title());
            created.setDescription(payload.description());
            created.setStatus(payload.status());
            created.setPriority(payload.priority());
            created.setDueTime(payload.dueTime());
            created.setSortOrder(payload.sortOrder());
            created.setCompletedTime(payload.completedTime());
            created.setClientUpdatedAt(envelope.clientUpdatedAt());
            created.setSyncSeq(nextSeq);
            created.setDeletedAt(null);
            created.setVersion(0);
            created.setDeleted(0L);
            created.setCreateBy(actor.operatorName());
            created.setCreateTime(now);
            created.setUpdateBy(actor.operatorName());
            created.setUpdateTime(now);
            todoMapper.insert(created);
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(created.getId())
                    .version(0)
                    .syncSeq(nextSeq)
                    .serverDeleted(false)
                    .build();
        }

        // 墓碑优先不变量：远端已删时拒收任何后续 UPSERT，彻底防止离线旧设备僵尸复活
        if (WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted())) {
            return staleTodoResult(envelope.clientUid(), existing);
        }

        // 离线新建超时重试幂等归并
        if (item.getId() == null && isIdenticalTodoPayload(existing, payload, envelope.clientUpdatedAt())) {
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(existing.getId())
                    .version(existing.getVersion())
                    .syncSeq(existing.getSyncSeq())
                    .serverDeleted(false)
                    .build();
        }

        // 客户端修改时间早于服务端已落库修改时间时判定陈旧忽略，返回远端最新状态
        if (existing.getClientUpdatedAt() != null
                && envelope.clientUpdatedAt().isBefore(existing.getClientUpdatedAt())) {
            return staleTodoResult(envelope.clientUid(), existing);
        }

        int currentVersion = existing.getVersion() != null ? existing.getVersion() : 0;
        int nextVersion = currentVersion + 1;
        long nextSeq = sequence.next();
        todoMapper.updateActiveWithVersion(
                existing.getId(),
                actor.ownerTenantId(),
                actor.userId(),
                payload.title(),
                payload.description(),
                payload.status(),
                payload.priority(),
                payload.dueTime(),
                payload.sortOrder(),
                payload.completedTime(),
                envelope.clientUpdatedAt(),
                nextSeq,
                currentVersion,
                nextVersion,
                actor.operatorName(),
                now
        );
        return WorkspaceSyncPushItemResultVO.builder()
                .clientUid(envelope.clientUid())
                .entityType(envelope.entityType().getCode())
                .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                .id(existing.getId())
                .version(nextVersion)
                .syncSeq(nextSeq)
                .serverDeleted(false)
                .build();
    }

    // ==================== 文本片段仲裁（墓碑优先 + 时间戳 LWW） ====================

    private WorkspaceSyncPushItemResultVO handleSnippetItem(
            WorkspaceActor actor,
            WorkspaceSyncPushItemRequest item,
            ValidatedPushEnvelope envelope,
            CursorSequence sequence,
            LocalDateTime now
    ) {
        ExtWsSnippet existing = snippetMapper.selectIncludingDeletedByOwnerAndClientUid(
                actor.ownerTenantId(), actor.userId(), envelope.clientUid()
        );

        if (envelope.action() == WorkspaceSyncAction.DELETE) {
            if (existing == null) {
                return WorkspaceSyncPushItemResultVO.builder()
                        .clientUid(envelope.clientUid())
                        .entityType(envelope.entityType().getCode())
                        .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                        .id(item.getId())
                        .serverDeleted(true)
                        .build();
            }
            if (WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted())) {
                return WorkspaceSyncPushItemResultVO.builder()
                        .clientUid(envelope.clientUid())
                        .entityType(envelope.entityType().getCode())
                        .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                        .id(existing.getId())
                        .version(existing.getVersion())
                        .syncSeq(existing.getSyncSeq())
                        .serverDeleted(true)
                        .build();
            }
            int currentVersion = existing.getVersion() != null ? existing.getVersion() : 0;
            int nextVersion = currentVersion + 1;
            long nextSeq = sequence.next();
            snippetMapper.logicalDeleteWithVersion(
                    existing.getId(),
                    actor.ownerTenantId(),
                    actor.userId(),
                    now,
                    envelope.clientUpdatedAt(),
                    nextSeq,
                    currentVersion,
                    nextVersion,
                    actor.operatorName(),
                    now
            );
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(existing.getId())
                    .version(nextVersion)
                    .syncSeq(nextSeq)
                    .serverDeleted(true)
                    .build();
        }

        // UPSERT 分支
        NormalizedSnippetPayload payload = WorkspaceSyncValidator.validateSnippetUpsert(item, properties);

        if (existing == null) {
            long activeCount = snippetMapper.countActiveByOwner(actor.ownerTenantId(), actor.userId());
            if (activeCount >= properties.getMaxSnippetsPerUser()) {
                throw new BusinessException(
                        ExtWorkspaceResultCode.WORKSPACE_QUOTA_EXCEEDED,
                        "个人常用文本片段数量已达上限 " + properties.getMaxSnippetsPerUser()
                );
            }
            long nextSeq = sequence.next();
            ExtWsSnippet created = new ExtWsSnippet();
            created.setTenantId(actor.ownerTenantId());
            created.setOwnerUserId(actor.userId());
            created.setClientUid(envelope.clientUid());
            created.setTitle(payload.title());
            created.setShortcut(payload.shortcut());
            created.setCategory(payload.category());
            created.setContent(payload.content());
            created.setUseCount(payload.useCount());
            created.setClientUpdatedAt(envelope.clientUpdatedAt());
            created.setSyncSeq(nextSeq);
            created.setDeletedAt(null);
            created.setVersion(0);
            created.setDeleted(0L);
            created.setCreateBy(actor.operatorName());
            created.setCreateTime(now);
            created.setUpdateBy(actor.operatorName());
            created.setUpdateTime(now);
            snippetMapper.insert(created);
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(created.getId())
                    .version(0)
                    .syncSeq(nextSeq)
                    .serverDeleted(false)
                    .build();
        }

        // 墓碑优先不变量：远端已删时拒收任何后续 UPSERT
        if (WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted())) {
            return staleSnippetResult(envelope.clientUid(), existing);
        }

        // 离线新建超时重试幂等归并
        if (item.getId() == null && isIdenticalSnippetPayload(existing, payload, envelope.clientUpdatedAt())) {
            return WorkspaceSyncPushItemResultVO.builder()
                    .clientUid(envelope.clientUid())
                    .entityType(envelope.entityType().getCode())
                    .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                    .id(existing.getId())
                    .version(existing.getVersion())
                    .syncSeq(existing.getSyncSeq())
                    .serverDeleted(false)
                    .build();
        }

        // 客户端修改时间早于服务端已落库修改时间时判定陈旧忽略
        if (existing.getClientUpdatedAt() != null
                && envelope.clientUpdatedAt().isBefore(existing.getClientUpdatedAt())) {
            return staleSnippetResult(envelope.clientUid(), existing);
        }

        int currentVersion = existing.getVersion() != null ? existing.getVersion() : 0;
        int nextVersion = currentVersion + 1;
        long nextSeq = sequence.next();
        snippetMapper.updateActiveWithVersion(
                existing.getId(),
                actor.ownerTenantId(),
                actor.userId(),
                payload.title(),
                payload.shortcut(),
                payload.category(),
                payload.content(),
                payload.useCount(),
                envelope.clientUpdatedAt(),
                nextSeq,
                currentVersion,
                nextVersion,
                actor.operatorName(),
                now
        );
        return WorkspaceSyncPushItemResultVO.builder()
                .clientUid(envelope.clientUid())
                .entityType(envelope.entityType().getCode())
                .status(WorkspaceSyncResultStatus.APPLIED.getCode())
                .id(existing.getId())
                .version(nextVersion)
                .syncSeq(nextSeq)
                .serverDeleted(false)
                .build();
    }

    // ==================== 辅助方法 ====================

    private void ensureCursorRowExists(WorkspaceActor actor, LocalDateTime now) {
        if (syncCursorMapper.selectByOwner(actor.ownerTenantId(), actor.userId()) != null) {
            return;
        }
        try {
            insertInitialCursorRow(actor, now);
        } catch (DuplicateKeyException ignored) {
            // 并发首次推送命中联合唯一约束时安全忽略，后续事务内 FOR UPDATE 直接锁定既有行
        }
    }

    private ExtWsSyncCursor insertInitialCursorRow(WorkspaceActor actor, LocalDateTime now) {
        ExtWsSyncCursor created = new ExtWsSyncCursor();
        created.setTenantId(actor.ownerTenantId());
        created.setOwnerUserId(actor.userId());
        created.setLastSeq(0L);
        created.setCreateBy(actor.operatorName());
        created.setCreateTime(now);
        created.setUpdateBy(actor.operatorName());
        created.setUpdateTime(now);
        syncCursorMapper.insert(created);
        return created;
    }

    private WorkspaceSyncPushItemResultVO conflictNoteResult(String clientUid, ExtWsNote existing) {
        boolean deleted = WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted());
        return WorkspaceSyncPushItemResultVO.builder()
                .clientUid(clientUid)
                .entityType("NOTE")
                .status(WorkspaceSyncResultStatus.CONFLICT.getCode())
                .errorMessage(deleted ? "远端便签已被删除，请保留本地冲突副本" : "远端便签版本已变更，请生成冲突副本")
                .id(existing.getId())
                .version(existing.getVersion())
                .syncSeq(existing.getSyncSeq())
                .serverDeleted(deleted)
                .serverRecord(WorkspaceSyncSnapshotAssembler.toNoteChange(existing, objectMapper))
                .build();
    }

    private WorkspaceSyncPushItemResultVO staleTodoResult(String clientUid, ExtWsTodo existing) {
        boolean deleted = WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted());
        return WorkspaceSyncPushItemResultVO.builder()
                .clientUid(clientUid)
                .entityType("TODO")
                .status(WorkspaceSyncResultStatus.STALE_IGNORED.getCode())
                .errorMessage(deleted ? "远端待办已删除，已忽略过期编辑防止复活" : "本地待办修改时间早于远端版本，已忽略")
                .id(existing.getId())
                .version(existing.getVersion())
                .syncSeq(existing.getSyncSeq())
                .serverDeleted(deleted)
                .serverRecord(WorkspaceSyncSnapshotAssembler.toTodoChange(existing))
                .build();
    }

    private WorkspaceSyncPushItemResultVO staleSnippetResult(String clientUid, ExtWsSnippet existing) {
        boolean deleted = WorkspaceSyncSnapshotAssembler.isDeleted(existing.getDeleted());
        return WorkspaceSyncPushItemResultVO.builder()
                .clientUid(clientUid)
                .entityType("SNIPPET")
                .status(WorkspaceSyncResultStatus.STALE_IGNORED.getCode())
                .errorMessage(deleted ? "远端文本片段已删除，已忽略过期编辑防止复活" : "本地文本片段修改时间早于远端版本，已忽略")
                .id(existing.getId())
                .version(existing.getVersion())
                .syncSeq(existing.getSyncSeq())
                .serverDeleted(deleted)
                .serverRecord(WorkspaceSyncSnapshotAssembler.toSnippetChange(existing))
                .build();
    }

    private static WorkspaceSyncPushItemResultVO rejectedResult(
            String clientUid,
            String entityType,
            BusinessException ex
    ) {
        return WorkspaceSyncPushItemResultVO.builder()
                .clientUid(clientUid)
                .entityType(entityType)
                .status(WorkspaceSyncResultStatus.REJECTED.getCode())
                .errorCode(ex.getCode())
                .errorMessage(ex.getMessage())
                .build();
    }

    private static boolean isIdenticalNotePayload(
            ExtWsNote existing,
            NormalizedNotePayload payload,
            LocalDateTime clientUpdatedAt
    ) {
        return Objects.equals(existing.getTitle(), payload.title())
                && Objects.equals(existing.getContent(), payload.content())
                && Objects.equals(existing.getPinned(), payload.pinned())
                && Objects.equals(existing.getTagsJson(), payload.tagsJson())
                && Objects.equals(existing.getClientUpdatedAt(), clientUpdatedAt);
    }

    private static boolean isIdenticalTodoPayload(
            ExtWsTodo existing,
            NormalizedTodoPayload payload,
            LocalDateTime clientUpdatedAt
    ) {
        return Objects.equals(existing.getTitle(), payload.title())
                && Objects.equals(existing.getDescription(), payload.description())
                && Objects.equals(existing.getStatus(), payload.status())
                && Objects.equals(existing.getPriority(), payload.priority())
                && Objects.equals(existing.getDueTime(), payload.dueTime())
                && Objects.equals(existing.getSortOrder(), payload.sortOrder())
                && Objects.equals(existing.getCompletedTime(), payload.completedTime())
                && Objects.equals(existing.getClientUpdatedAt(), clientUpdatedAt);
    }

    private static boolean isIdenticalSnippetPayload(
            ExtWsSnippet existing,
            NormalizedSnippetPayload payload,
            LocalDateTime clientUpdatedAt
    ) {
        return Objects.equals(existing.getTitle(), payload.title())
                && Objects.equals(existing.getShortcut(), payload.shortcut())
                && Objects.equals(existing.getCategory(), payload.category())
                && Objects.equals(existing.getContent(), payload.content())
                && Objects.equals(existing.getUseCount(), payload.useCount())
                && Objects.equals(existing.getClientUpdatedAt(), clientUpdatedAt);
    }

    /**
     * 事务内无间隙单调序号累加器，仅当记录实际写入落库时才推进游标。
     */
    private static final class CursorSequence {

        private long current;

        private CursorSequence(long initial) {
            this.current = initial;
        }

        private long next() {
            this.current += 1L;
            return this.current;
        }

        private long current() {
            return this.current;
        }
    }
}
