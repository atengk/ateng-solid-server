package io.github.atengk.solid.ext.workflow.vo;

import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 流程实例全量聚合详情视图对象（个人视角按参与节点并集剥离 {@code HIDDEN}；监控视角保留全量并标注失效受派人）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowInstanceDetailVO {

    /**
     * 实例基本信息（内含当前视角合规后的 {@code formData}）
     */
    private WorkflowInstanceVO instance;

    /**
     * 实例对应发布版本的不可变流程图
     */
    private ProcessGraph graph;

    /**
     * 实例对应发布版本的规范表单 Schema
     */
    @Builder.Default
    private Map<String, Object> formSchema = new LinkedHashMap<>();

    /**
     * 当前查看视角下的字段只读权限提示（隐藏字段已被彻底剔除）
     */
    @Builder.Default
    private Map<String, FieldPermission> effectiveFieldPermissions = new LinkedHashMap<>();

    /**
     * 流程全局策略
     */
    private ProcessPolicy policy;

    /**
     * 五态节点运行高亮状态字典（{@code COMPLETED / CURRENT / REJECTED / RETURNED / PENDING}）
     */
    @Builder.Default
    private Map<String, String> nodeStatusMap = new LinkedHashMap<>();

    /**
     * 审批流转历史列表
     */
    @Builder.Default
    private List<WorkflowTaskHistoryVO> histories = Collections.emptyList();

    /**
     * 当前未决待办任务列表（监控视角携带 {@code assigneeInactive} 标红标记）
     */
    @Builder.Default
    private List<WorkflowTaskVO> pendingTasks = Collections.emptyList();

    /**
     * 视图模式标识（{@code PERSONAL / MONITOR}）
     */
    private String viewMode;

    /**
     * 当前操作人是否可发起撤回
     */
    private boolean canWithdraw;

    /**
     * 当前操作人是否可重提（仅发起人且实例处于 {@code RETURNED}）
     */
    private boolean canResubmit;

    /**
     * 当前操作人是否具备管理员干预权限（改派 / 终止，仅供监控视图参考）
     */
    private boolean canIntervene;

    /**
     * 若存在 {@code RETURNED} 状态且由发起人重提时的起草自选节点规则列表
     */
    @Builder.Default
    private List<WorkflowAvailableDefinitionVO.StarterSelectableNodeVO> starterSelectableNodes = Collections.emptyList();
}
