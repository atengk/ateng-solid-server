package io.github.atengk.solid.ext.workspace.request;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 个人效率工作空间批量推送单条变更明细，按 {@code entityType} 分别承载便签、待办或文本片段字段。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class WorkspaceSyncPushItemRequest {

    /**
     * 实体类型（{@code NOTE} / {@code TODO} / {@code SNIPPET}）
     */
    private String entityType;

    /**
     * 同步动作（{@code UPSERT} / {@code DELETE}）
     */
    private String action;

    /**
     * 服务端 64 位雪花主键（离线首次新建可为空）
     */
    private Long id;

    /**
     * 客户端离线幂等键（必填，1~64 位安全字符 {@code [a-zA-Z0-9._:-]}）
     */
    private String clientUid;

    /**
     * 客户端基线版本号（便签更新/删除时须与服务端当前 {@code version} 严格一致）
     */
    private Integer baseVersion;

    /**
     * 客户端最近修改时间（必填，待办/片段 LWW 冲突裁决基准）
     */
    private LocalDateTime clientUpdatedAt;

    /**
     * 标题（便签/待办 <= 200 字符，文本片段 <= 128 字符）
     */
    private String title;

    /**
     * 正文内容（便签默认上限 100,000 字符，文本片段默认上限 20,000 字符）
     */
    private String content;

    /**
     * 便签是否置顶（默认 {@code false}）
     */
    private Boolean pinned;

    /**
     * 便签标签列表（最多 10 个，单个 <= 32 字符，JSON 序列化总长 <= 512 字符）
     */
    private List<String> tags;

    /**
     * 待办补充描述（可选，<= 2000 字符）
     */
    private String description;

    /**
     * 待办状态（{@code TODO} / {@code DOING} / {@code DONE}，默认 {@code TODO}）
     */
    private String status;

    /**
     * 待办优先级（{@code LOW} / {@code MEDIUM} / {@code HIGH}，默认 {@code MEDIUM}）
     */
    private String priority;

    /**
     * 待办截止时间（可选）
     */
    private LocalDateTime dueTime;

    /**
     * 待办同列排序权重（默认 {@code 0}）
     */
    private Integer sortOrder;

    /**
     * 待办完成时间（可选）
     */
    private LocalDateTime completedTime;

    /**
     * 文本片段快捷触发词（可选，<= 64 字符）
     */
    private String shortcut;

    /**
     * 文本片段自定义分组分类（可选，<= 64 字符）
     */
    private String category;

    /**
     * 文本片段累计使用次数（默认 {@code 0}，不得为负）
     */
    private Integer useCount;
}
