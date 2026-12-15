package io.github.atengk.solid.ext.workflow.request;

import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 保存或更新流程定义草稿请求参数（支持携带乐观锁 {@code version} 防并发覆盖）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowSaveDraftRequest {

    /**
     * 流程唯一编码
     */
    @NotBlank(message = "流程编码不能为空")
    @Size(max = 64, message = "流程编码长度不能超过 64 个字符")
    private String processKey;

    /**
     * 流程中文名称
     */
    @NotBlank(message = "流程名称不能为空")
    @Size(max = 128, message = "流程名称长度不能超过 128 个字符")
    private String name;

    /**
     * 流程业务分类编码（WorkflowCategoryEnum，默认 GENERAL）
     */
    @Size(max = 32, message = "流程分类长度不能超过 32 个字符")
    private String category;

    /**
     * 流程图拓扑定义
     */
    @NotNull(message = "流程图定义不能为空")
    private ProcessGraph graph;

    /**
     * 规范化表单结构 Schema
     */
    private Map<String, Object> formSchema = new LinkedHashMap<>();

    /**
     * 节点级字段权限矩阵
     */
    private Map<String, Map<String, FieldPermission>> fieldPermissions = new LinkedHashMap<>();

    /**
     * 流程全局策略
     */
    private ProcessPolicy policy;

    /**
     * 可选乐观锁版本号（更新已有草稿时建议传入以检测并发覆盖冲突）
     */
    private Integer version;
}
