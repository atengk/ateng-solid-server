package io.github.atengk.solid.ext.workflow.request;

import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 流程定义草稿与规范化表单干跑校验请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowValidateDefinitionRequest {

    /**
     * 可选流程编码
     */
    @Size(max = 64, message = "流程编码长度不能超过 64 个字符")
    private String processKey;

    /**
     * 待校验流程拓扑图
     */
    @NotNull(message = "流程图定义不能为空")
    private ProcessGraph graph;

    /**
     * 待校验规范化表单 Schema（14+3 白名单）
     */
    private Map<String, Object> formSchema = new LinkedHashMap<>();

    /**
     * 待校验节点级字段权限矩阵
     */
    private Map<String, Map<String, FieldPermission>> fieldPermissions = new LinkedHashMap<>();

    /**
     * 待校验流程全局治理策略
     */
    private ProcessPolicy policy;
}
