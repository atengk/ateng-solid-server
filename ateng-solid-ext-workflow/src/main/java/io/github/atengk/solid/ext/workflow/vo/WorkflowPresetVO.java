package io.github.atengk.solid.ext.workflow.vo;

import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内置只读示范流程预设模板视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowPresetVO {

    /**
     * 预设模板唯一标识
     */
    private String presetKey;

    /**
     * 推荐草稿流程编码前缀
     */
    private String suggestedKey;

    /**
     * 预设流程中文名称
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
     * 适用场景说明
     */
    private String description;

    /**
     * 流程拓扑图定义（含节点坐标与折线锚点）
     */
    private ProcessGraph graph;

    /**
     * 规范化表单结构 Schema（14+3 白名单）
     */
    @Builder.Default
    private Map<String, Object> formSchema = new LinkedHashMap<>();

    /**
     * 节点级字段权限矩阵（含 {@code subformKey.childKey}）
     */
    @Builder.Default
    private Map<String, Map<String, FieldPermission>> fieldPermissions = new LinkedHashMap<>();

    /**
     * 流程全局策略配置
     */
    private ProcessPolicy policy;
}
