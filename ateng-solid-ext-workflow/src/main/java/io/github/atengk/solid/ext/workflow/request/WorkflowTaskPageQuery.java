package io.github.atengk.solid.ext.workflow.request;

import io.github.atengk.boot.core.model.PageQuery;
import io.github.atengk.boot.workflow.enums.WorkflowTaskStatus;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 待办与已办任务分页查询请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class WorkflowTaskPageQuery extends PageQuery {

    /**
     * 指定实例主键过滤
     */
    private Long instanceId;

    /**
     * 指定审批节点标识过滤
     */
    @Size(max = 64, message = "节点标识长度不能超过 64 个字符")
    private String nodeId;

    /**
     * 任务状态过滤
     */
    private WorkflowTaskStatus status;
}
