package io.github.atengk.solid.ext.workflow.vo;

import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 受节点策略过滤后的允许退回前置目标节点视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowReturnableNodeVO {

    /**
     * 可退回的目标节点标识
     */
    private String nodeId;

    /**
     * 目标节点名称
     */
    private String nodeName;

    /**
     * 目标节点类型（START / USER_TASK）
     */
    private WorkflowNodeType nodeType;
}
