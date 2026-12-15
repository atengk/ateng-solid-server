package io.github.atengk.solid.ext.workflow.preset;

import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 内置只读示范流程预设模板模型（双端设计器与 VBen SVG 预览 1:1 兼容，严禁经 Flyway 写入业务表）。
 *
 * @param presetKey        预设模板唯一标识
 * @param suggestedKey     推荐保存草稿时使用的流程编码前缀
 * @param name             预设流程中文名称
 * @param category         预设静态业务分类编码（{@code WorkflowCategoryEnum}）
 * @param description      适用场景简述
 * @param graph            含完整节点坐标与连线拐点的标准流程图定义
 * @param formSchema       遵循 14+3 规范白名单的表单 Schema
 * @param fieldPermissions 节点级字段权限矩阵（含 {@code subformKey.childKey}）
 * @param policy           默认流程全局治理策略
 * @author Ateng
 * @since 2026-12-15
 */
public record WorkflowPresetDefinition(
        String presetKey,
        String suggestedKey,
        String name,
        String category,
        String description,
        ProcessGraph graph,
        Map<String, Object> formSchema,
        Map<String, Map<String, FieldPermission>> fieldPermissions,
        ProcessPolicy policy
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
