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
 * 发起申请页已发布且当前用户有权发起的流程定义聚合视图对象（含发起节点字段权限与自选候选约束）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowAvailableDefinitionVO {

    /**
     * 流程编码
     */
    private String processKey;

    /**
     * 流程名称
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
     * 当前生效发布版本号
     */
    private Integer versionNo;

    /**
     * 已发布流程图快照
     */
    private ProcessGraph graph;

    /**
     * 已发布规范表单 Schema
     */
    @Builder.Default
    private Map<String, Object> formSchema = new LinkedHashMap<>();

    /**
     * {@code START} 节点有效字段权限矩阵
     */
    @Builder.Default
    private Map<String, FieldPermission> startFieldPermissions = new LinkedHashMap<>();

    /**
     * 流程全局策略
     */
    private ProcessPolicy policy;

    /**
     * 需发起人自选审批人的节点元数据列表
     */
    @Builder.Default
    private List<StarterSelectableNodeVO> starterSelectableNodes = Collections.emptyList();

    /**
     * 发起人自选审批人节点候选规则摘要。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StarterSelectableNodeVO {

        /**
         * 节点唯一标识
         */
        private String nodeId;

        /**
         * 节点名称
         */
        private String nodeName;

        /**
         * 候选池类型（USER / ROLE / DEPT，可空表示全租户在职成员可选）
         */
        private String candidateType;

        /**
         * 允许选择的候选主键列表（空列表表示不限定具体候选池）
         */
        @Builder.Default
        private List<String> candidateIds = Collections.emptyList();

        /**
         * 是否允许发起人自选多人（会签或或签）
         */
        private boolean multiple;
    }
}
