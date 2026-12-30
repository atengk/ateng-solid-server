package io.github.atengk.solid.ext.workspace.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 同步协议中三列待办看板条目的强类型载荷视图（墓碑行仅保留核心元信息）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspaceTodoPayloadVO {

    /**
     * 待办标题
     */
    private String title;

    /**
     * 补充描述（墓碑精简快照下可为空）
     */
    private String description;

    /**
     * 看板状态（{@code TODO} / {@code DOING} / {@code DONE}）
     */
    private String status;

    /**
     * 优先级（{@code LOW} / {@code MEDIUM} / {@code HIGH}）
     */
    private String priority;

    /**
     * 截止时间
     */
    private LocalDateTime dueTime;

    /**
     * 同列排序权重
     */
    private Integer sortOrder;

    /**
     * 完成时间
     */
    private LocalDateTime completedTime;
}
