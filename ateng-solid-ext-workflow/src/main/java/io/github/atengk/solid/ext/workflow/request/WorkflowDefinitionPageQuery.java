package io.github.atengk.solid.ext.workflow.request;

import io.github.atengk.boot.core.model.PageQuery;
import io.github.atengk.boot.workflow.enums.ProcessDefinitionStatus;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 流程定义管理分页查询请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class WorkflowDefinitionPageQuery extends PageQuery {

    /**
     * 流程编码精确过滤
     */
    @Size(max = 64, message = "流程编码长度不能超过 64 个字符")
    private String processKey;

    /**
     * 流程名称模糊搜索关键字
     */
    @Size(max = 128, message = "流程名称关键字长度不能超过 128 个字符")
    private String nameKeyword;

    /**
     * 流程分类过滤（WorkflowCategoryEnum）
     */
    @Size(max = 32, message = "流程分类长度不能超过 32 个字符")
    private String category;

    /**
     * 流程定义状态过滤（DRAFT / PUBLISHED / SUSPENDED）
     */
    private ProcessDefinitionStatus status;
}
