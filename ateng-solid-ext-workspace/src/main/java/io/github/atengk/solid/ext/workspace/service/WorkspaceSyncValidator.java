package io.github.atengk.solid.ext.workspace.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workspace.enums.WorkspaceEntityType;
import io.github.atengk.solid.ext.workspace.enums.WorkspaceSyncAction;
import io.github.atengk.solid.ext.workspace.enums.WorkspaceTodoPriority;
import io.github.atengk.solid.ext.workspace.enums.WorkspaceTodoStatus;
import io.github.atengk.solid.ext.workspace.properties.SolidExtWorkspaceProperties;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPullRequest;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPushItemRequest;
import io.github.atengk.solid.ext.workspace.result.ExtWorkspaceResultCode;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 个人效率工作空间同步协议入参校验与标准化工具：集中维护游标夹逼、{@code clientUid} 安全正则、
 * 实体/动作枚举解析、正文/标题/标签长度边界及标签 JSON 编解码逻辑。
 *
 * @author Ateng
 * @since 2026-12-30
 */
public final class WorkspaceSyncValidator {

    private static final Pattern CLIENT_UID_PATTERN = Pattern.compile("^[a-zA-Z0-9._:-]{1,64}$");
    private static final int NOTE_TITLE_MAX_LENGTH = 200;
    private static final int NOTE_MAX_TAGS = 10;
    private static final int NOTE_TAG_MAX_LENGTH = 32;
    private static final int NOTE_TAGS_JSON_MAX_LENGTH = 512;
    private static final int TODO_TITLE_MAX_LENGTH = 200;
    private static final int TODO_DESC_MAX_LENGTH = 2000;
    private static final int SNIPPET_TITLE_MAX_LENGTH = 128;
    private static final int SNIPPET_SHORTCUT_MAX_LENGTH = 64;
    private static final int SNIPPET_CATEGORY_MAX_LENGTH = 64;
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };

    private WorkspaceSyncValidator() {
    }

    /**
     * 校验并规范化增量拉取请求参数（负游标与非正分页大小抛 {@code 130006}，超上限夹逼至 {@code maxPullLimit}）。
     *
     * @param request    原始拉取请求体（允许为 {@code null}）
     * @param properties 工作空间配置属性
     * @return 规范化后的游标与拉取条数
     */
    public static NormalizedPullQuery normalizePullQuery(
            WorkspaceSyncPullRequest request,
            SolidExtWorkspaceProperties properties
    ) {
        long cursor = request != null && request.getCursor() != null ? request.getCursor() : 0L;
        if (cursor < 0L) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_CURSOR_INVALID,
                    "同步游标不能为负数"
            );
        }

        int defaultLimit = Math.max(1, properties.getDefaultPullLimit());
        int maxLimit = Math.max(defaultLimit, properties.getMaxPullLimit());
        int rawLimit = request != null && request.getLimit() != null ? request.getLimit() : defaultLimit;
        if (rawLimit <= 0) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_CURSOR_INVALID,
                    "拉取条数上限必须大于 0"
            );
        }
        int clampedLimit = Math.min(rawLimit, maxLimit);
        return new NormalizedPullQuery(cursor, clampedLimit);
    }

    /**
     * 校验单条推送的公共信封字段（实体类型、动作类型、{@code clientUid}、{@code clientUpdatedAt}）。
     *
     * @param item 单条推送明细
     * @return 校验通过后的公共信封快照
     * @throws BusinessException 参数非法抛 {@code 130001}，实体或动作不支持抛 {@code 130005}
     */
    public static ValidatedPushEnvelope validatePushEnvelope(WorkspaceSyncPushItemRequest item) {
        if (item == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "推送条目不能为空"
            );
        }
        WorkspaceEntityType entityType = WorkspaceEntityType.fromCode(item.getEntityType());
        WorkspaceSyncAction action = WorkspaceSyncAction.fromCode(item.getAction());
        if (entityType == null || action == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_UNSUPPORTED_ENTITY_OR_ACTION,
                    "不支持的实体类型或同步动作"
            );
        }
        String clientUid = trimToNull(item.getClientUid());
        if (clientUid == null || !CLIENT_UID_PATTERN.matcher(clientUid).matches()) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "clientUid 必填且须为 1~64 位合法安全字符"
            );
        }
        if (item.getClientUpdatedAt() == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "clientUpdatedAt 不能为空"
            );
        }
        return new ValidatedPushEnvelope(entityType, action, clientUid, item.getClientUpdatedAt());
    }

    /**
     * 校验并规范化 Markdown 便签写入载荷。
     *
     * @param item         单条推送请求
     * @param properties   工作空间配置属性
     * @param objectMapper JSON 序列化器
     * @return 规范化后的便签写入载荷
     */
    public static NormalizedNotePayload validateNoteUpsert(
            WorkspaceSyncPushItemRequest item,
            SolidExtWorkspaceProperties properties,
            ObjectMapper objectMapper
    ) {
        String title = trimToNull(item.getTitle());
        if (title == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "便签标题不能为空"
            );
        }
        if (title.length() > NOTE_TITLE_MAX_LENGTH) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                    "便签标题长度不能超过 " + NOTE_TITLE_MAX_LENGTH + " 字符"
            );
        }
        String content = item.getContent() != null ? item.getContent() : "";
        int maxContentLen = Math.max(1, properties.getMaxNoteContentLength());
        if (content.length() > maxContentLen) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                    "便签正文长度不能超过 " + maxContentLen + " 字符"
            );
        }
        int pinned = Boolean.TRUE.equals(item.getPinned()) ? 1 : 0;
        String tagsJson = normalizeAndSerializeTags(item.getTags(), objectMapper);
        return new NormalizedNotePayload(title, content, pinned, tagsJson);
    }

    /**
     * 校验并规范化三列待办看板写入载荷。
     *
     * @param item 单条推送请求
     * @return 规范化后的待办写入载荷
     */
    public static NormalizedTodoPayload validateTodoUpsert(WorkspaceSyncPushItemRequest item) {
        String title = trimToNull(item.getTitle());
        if (title == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "待办标题不能为空"
            );
        }
        if (title.length() > TODO_TITLE_MAX_LENGTH) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                    "待办标题长度不能超过 " + TODO_TITLE_MAX_LENGTH + " 字符"
            );
        }
        String description = item.getDescription();
        if (description != null && description.length() > TODO_DESC_MAX_LENGTH) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                    "待办描述长度不能超过 " + TODO_DESC_MAX_LENGTH + " 字符"
            );
        }
        WorkspaceTodoStatus status = StringUtils.hasText(item.getStatus())
                ? WorkspaceTodoStatus.fromCode(item.getStatus())
                : WorkspaceTodoStatus.TODO;
        if (status == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "不支持的待办状态（仅支持 TODO / DOING / DONE）"
            );
        }
        WorkspaceTodoPriority priority = StringUtils.hasText(item.getPriority())
                ? WorkspaceTodoPriority.fromCode(item.getPriority())
                : WorkspaceTodoPriority.MEDIUM;
        if (priority == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "不支持的待办优先级（仅支持 LOW / MEDIUM / HIGH）"
            );
        }
        int sortOrder = item.getSortOrder() != null ? item.getSortOrder() : 0;
        return new NormalizedTodoPayload(
                title,
                description,
                status.getCode(),
                priority.getCode(),
                item.getDueTime(),
                sortOrder,
                item.getCompletedTime()
        );
    }

    /**
     * 校验并规范化常用文本片段写入载荷。
     *
     * @param item       单条推送请求
     * @param properties 工作空间配置属性
     * @return 规范化后的文本片段写入载荷
     */
    public static NormalizedSnippetPayload validateSnippetUpsert(
            WorkspaceSyncPushItemRequest item,
            SolidExtWorkspaceProperties properties
    ) {
        String title = trimToNull(item.getTitle());
        if (title == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "文本片段标题不能为空"
            );
        }
        if (title.length() > SNIPPET_TITLE_MAX_LENGTH) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                    "文本片段标题长度不能超过 " + SNIPPET_TITLE_MAX_LENGTH + " 字符"
            );
        }
        String shortcut = trimToNull(item.getShortcut());
        if (shortcut != null && shortcut.length() > SNIPPET_SHORTCUT_MAX_LENGTH) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                    "快捷触发词长度不能超过 " + SNIPPET_SHORTCUT_MAX_LENGTH + " 字符"
            );
        }
        String category = trimToNull(item.getCategory());
        if (category != null && category.length() > SNIPPET_CATEGORY_MAX_LENGTH) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                    "文本片段分类长度不能超过 " + SNIPPET_CATEGORY_MAX_LENGTH + " 字符"
            );
        }
        if (item.getContent() == null) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "文本片段正文不能为空"
            );
        }
        int maxContentLen = Math.max(1, properties.getMaxSnippetContentLength());
        if (item.getContent().length() > maxContentLen) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                    "文本片段正文长度不能超过 " + maxContentLen + " 字符"
            );
        }
        int useCount = item.getUseCount() != null ? item.getUseCount() : 0;
        if (useCount < 0) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "文本片段使用次数不能为负数"
            );
        }
        return new NormalizedSnippetPayload(title, shortcut, category, item.getContent(), useCount);
    }

    /**
     * 校验、去重并序列化便签标签列表（最多 10 个、单个 <= 32 字符、JSON <= 512 字符）。
     *
     * @param rawTags      原始标签列表
     * @param objectMapper JSON 序列化器
     * @return JSON 字符串或 {@code null}（空列表时）
     */
    public static String normalizeAndSerializeTags(List<String> rawTags, ObjectMapper objectMapper) {
        if (CollectionUtils.isEmpty(rawTags)) {
            return null;
        }
        Set<String> uniqueTags = new LinkedHashSet<>(rawTags.size());
        for (String raw : rawTags) {
            String trimmed = trimToNull(raw);
            if (trimmed == null) {
                continue;
            }
            if (trimmed.length() > NOTE_TAG_MAX_LENGTH) {
                throw new BusinessException(
                        ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                        "单个标签长度不能超过 " + NOTE_TAG_MAX_LENGTH + " 字符"
                );
            }
            uniqueTags.add(trimmed);
            if (uniqueTags.size() > NOTE_MAX_TAGS) {
                throw new BusinessException(
                        ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                        "单条便签标签数量不能超过 " + NOTE_MAX_TAGS + " 个"
                );
            }
        }
        if (uniqueTags.isEmpty()) {
            return null;
        }
        try {
            String json = objectMapper.writeValueAsString(new ArrayList<>(uniqueTags));
            if (json.length() > NOTE_TAGS_JSON_MAX_LENGTH) {
                throw new BusinessException(
                        ExtWorkspaceResultCode.WORKSPACE_CONTENT_LIMIT_EXCEEDED,
                        "便签标签序列化总长度不能超过 " + NOTE_TAGS_JSON_MAX_LENGTH + " 字符"
                );
            }
            return json;
        } catch (JsonProcessingException ex) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SYNC_REQUEST_INVALID,
                    "便签标签序列化失败",
                    ex
            );
        }
    }

    /**
     * 反序列化存储态标签 JSON 为不可变列表，解析失败或为空时安全兜底返回空列表。
     *
     * @param tagsJson     数据库存储的 JSON 数组文本
     * @param objectMapper JSON 反序列化器
     * @return 标签列表（永不为 {@code null}）
     */
    public static List<String> parseTags(String tagsJson, ObjectMapper objectMapper) {
        if (!StringUtils.hasText(tagsJson)) {
            return Collections.emptyList();
        }
        try {
            List<String> parsed = objectMapper.readValue(tagsJson, STRING_LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (JsonProcessingException ex) {
            return Collections.emptyList();
        }
    }

    /**
     * 去除字符串首尾空白，若为空白则返回 {@code null}。
     *
     * @param value 原始文本
     * @return 去空白后的文本或 {@code null}
     */
    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public record NormalizedPullQuery(long cursor, int limit) {
    }

    public record ValidatedPushEnvelope(
            WorkspaceEntityType entityType,
            WorkspaceSyncAction action,
            String clientUid,
            LocalDateTime clientUpdatedAt
    ) {
    }

    public record NormalizedNotePayload(
            String title,
            String content,
            Integer pinned,
            String tagsJson
    ) {
    }

    public record NormalizedTodoPayload(
            String title,
            String description,
            String status,
            String priority,
            LocalDateTime dueTime,
            Integer sortOrder,
            LocalDateTime completedTime
    ) {
    }

    public record NormalizedSnippetPayload(
            String title,
            String shortcut,
            String category,
            String content,
            Integer useCount
    ) {
    }
}
