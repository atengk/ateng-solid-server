package io.github.atengk.solid.ext.workflow.vo;

import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 待办任务办理抽屉详情视图对象（含节点字段权限、已剥离 {@code HIDDEN} 的表单、节点高亮与可执行动作能力）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowTaskDetailVO {

    /**
     * 当前待办任务视图
     */
    private WorkflowTaskVO task;

    /**
     * 所属流程实例详情（已按当前任务节点剥离 {@code HIDDEN} 字段）
     */
    private WorkflowInstanceVO instance;

    /**
     * 实例不可变流程图快照
     */
    private ProcessGraph graph;

    /**
     * 规范表单 Schema
     */
    @Builder.Default
    private Map<String, Object> formSchema = new LinkedHashMap<>();

    /**
     * 当前任务节点生效的字段权限矩阵（已排除 {@code HIDDEN} 键）
     */
    @Builder.Default
    private Map<String, FieldPermission> fieldPermissions = new LinkedHashMap<>();

    /**
     * 当前任务节点五态流转图高亮状态字典
     */
    @Builder.Default
    private Map<String, String> nodeStatusMap = new LinkedHashMap<>();

    /**
     * 审批流转历史列表
     */
    @Builder.Default
    private List<WorkflowTaskHistoryVO> histories = Collections.emptyList();

    /**
     * 当前任务可执行动作与退回约束能力描述
     */
    private TaskAvailableActionsVO availableActions;

    /**
     * 审批节点策略决定当前待办可执行的动作能力清单。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TaskAvailableActionsVO {

        private boolean approve;

        private boolean reject;

        private boolean returnTask;

        private boolean transfer;

        private boolean cc;

        private String returnScope;
    }
}
