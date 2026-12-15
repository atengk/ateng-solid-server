package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 已发布不可变流程定义版本快照视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowDefinitionVersionVO {

    /**
     * 版本快照主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /**
     * 所属工作租户主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long tenantId;

    /**
     * 主流程定义主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long processDefId;

    /**
     * 流程编码
     */
    private String processKey;

    /**
     * 版本号
     */
    private Integer versionNo;

    /**
     * 版本快照流程名称
     */
    private String name;

    /**
     * 流程分类编码
     */
    private String category;

    /**
     * 流程分类中文标签
     */
    private String categoryLabel;

    /**
     * 已发布流程图快照
     */
    private ProcessGraph graph;

    /**
     * 已发布表单 Schema 快照
     */
    @Builder.Default
    private Map<String, Object> formSchema = new LinkedHashMap<>();

    /**
     * 已发布节点字段权限矩阵快照
     */
    @Builder.Default
    private Map<String, Map<String, FieldPermission>> fieldPermissions = new LinkedHashMap<>();

    /**
     * 已发布全局策略快照
     */
    private ProcessPolicy policy;

    /**
     * 服务端是否允许 SpEL 条件求值（前端据此限制或启用表达式编辑能力）
     */
    private boolean spelEnabled;

    /**
     * 发布时间
     */
    private LocalDateTime createTime;
}
