package io.github.atengk.solid.ext.workflow.security;

import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.workflow.core.FieldPermissionGuard;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.solid.ext.workflow.support.WorkflowNodePolicySupport;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 多视角读侧表单 {@code HIDDEN} 字段（含 {@code subformKey.childKey} 明细列）剥离仲裁器。
 * <p>
 * 复用底座 {@code [B72]} {@link FieldPermissionGuard#stripHiddenFields} 能力，精准落实四类查看视角：
 * 1) 待办办理视角：严格按当前任务所在节点矩阵裁剪；
 * 2) 个人实例详情视角：收集用户真实关联节点集合（发起 {@code START}、历次/在途 {@code USER_TASK}、
 * 自动 {@code CC_TASK}），执行“存在至少一关联节点非 {@code HIDDEN} 即保留、全关联节点均 {@code HIDDEN} 则剥离”；
 * 3) 纯人工抄送（无其他关联节点）：执行最小权限原则，剥离在 {@code START} 或版本内任意节点曾标为 {@code HIDDEN} 的字段；
 * 4) 实例监控视角：保留全量原始表单数据与全部字段。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class WorkflowFormReadMasker {

    private final FieldPermissionGuard fieldPermissionGuard = new FieldPermissionGuard();

    /**
     * 计算待办办理视角有效只读/编辑字段权限矩阵。
     *
     * @param version    流程发布版本快照
     * @param taskNodeId 当前审批任务节点标识
     * @return 字段路径到权限枚举映射
     */
    public Map<String, FieldPermission> resolveTaskPermissions(ProcessDefinitionVersion version, String taskNodeId) {
        return fieldPermissionGuard.getEffectivePermissions(version, taskNodeId);
    }

    /**
     * 判断指定待办节点是否存在生效的 {@link FieldPermission#REQUIRED} 必填字段。
     * <p>
     * 严格对齐底座 {@link FieldPermissionGuard} 校验口径：当子表列（{@code subformKey.childKey}）标记为
     * {@code REQUIRED} 但其父级子表（{@code subformKey}）处于不可写态（{@code READONLY} 或 {@code HIDDEN}）时，
     * 忽略该子列的必填约束。
     * </p>
     *
     * @param version    流程发布版本快照
     * @param taskNodeId 当前审批任务节点标识
     * @return {@code true} 表示存在生效必填字段（不允许快捷无表单批量同意）
     */
    public boolean hasEffectiveRequiredFields(ProcessDefinitionVersion version, String taskNodeId) {
        return hasEffectiveRequiredFields(resolveTaskPermissions(version, taskNodeId));
    }

    /**
     * 判断指定待办节点是否允许快捷批量同意（即不存在生效的必填字段）。
     *
     * @param version    流程发布版本快照
     * @param taskNodeId 当前审批任务节点标识
     * @return {@code true} 表示允许快捷批量同意
     */
    public boolean isQuickApproveAllowed(ProcessDefinitionVersion version, String taskNodeId) {
        return !hasEffectiveRequiredFields(version, taskNodeId);
    }

    /**
     * 基于有效权限矩阵判断是否存在生效的 {@link FieldPermission#REQUIRED} 必填字段。
     *
     * @param effectivePermissions 节点有效字段权限矩阵
     * @return {@code true} 表示存在生效必填字段
     */
    public static boolean hasEffectiveRequiredFields(Map<String, FieldPermission> effectivePermissions) {
        if (CollectionUtils.isEmpty(effectivePermissions)) {
            return false;
        }
        for (Map.Entry<String, FieldPermission> entry : effectivePermissions.entrySet()) {
            if (entry.getValue() != FieldPermission.REQUIRED) {
                continue;
            }
            String fieldKey = entry.getKey();
            if (!StringUtils.hasText(fieldKey)) {
                continue;
            }
            int dotIdx = fieldKey.indexOf('.');
            if (dotIdx > 0 && dotIdx < fieldKey.length() - 1) {
                String parentKey = fieldKey.substring(0, dotIdx);
                FieldPermission parentPerm = effectivePermissions.get(parentKey);
                if (parentPerm != null && !parentPerm.isWritable()) {
                    // 父级子表为 READONLY 或 HIDDEN 时，按底座规则忽略子列 REQUIRED 约束
                    continue;
                }
            }
            return true;
        }
        return false;
    }

    /**
     * 按待办节点有效权限矩阵剥离 {@code HIDDEN} 字段（覆盖顶层字段与 {@code subformKey.childKey}）。
     *
     * @param version    流程发布版本快照
     * @param taskNodeId 当前审批任务节点标识
     * @param formData   原始实例表单数据
     * @return 剥离隐藏字段后的全新表单数据副本
     */
    public Map<String, Object> maskForTask(
            ProcessDefinitionVersion version,
            String taskNodeId,
            Map<String, Object> formData
    ) {
        return fieldPermissionGuard.stripHiddenFields(resolveTaskPermissions(version, taskNodeId), formData);
    }

    /**
     * 按个人参与身份仲裁生成当前用户在实例详情页的生效只读字段权限矩阵。
     *
     * @param version     流程发布版本快照
     * @param participant 当前用户在实例内的真实参与身份快照
     * @return 仲裁后的只读/隐藏字段权限映射（非 HIDDEN 字段统一收敛为 {@link FieldPermission#READONLY}）
     */
    public Map<String, FieldPermission> computePersonalEffectivePermissions(
            ProcessDefinitionVersion version,
            WorkflowParticipantView participant
    ) {
        if (version == null || CollectionUtils.isEmpty(version.getFieldPermissions()) || participant == null) {
            return Collections.emptyMap();
        }
        Map<String, Map<String, FieldPermission>> matrix = version.getFieldPermissions();
        Set<String> allFieldKeys = collectAllFieldKeys(matrix);
        if (allFieldKeys.isEmpty()) {
            return Collections.emptyMap();
        }

        Set<String> relatedNodeIds = collectRelatedNodeIds(version, participant);
        Map<String, FieldPermission> effective = new LinkedHashMap<>(allFieldKeys.size());
        if (!relatedNodeIds.isEmpty()) {
            // 常规参与人：在关联节点集合中“存在至少一节点非 HIDDEN 即展示，全关联节点均 HIDDEN 则剥离”
            for (String fieldKey : allFieldKeys) {
                boolean anyVisible = false;
                for (String nodeId : relatedNodeIds) {
                    Map<String, FieldPermission> nodePerms = matrix.get(nodeId);
                    FieldPermission perm = nodePerms != null ? nodePerms.get(fieldKey) : null;
                    if (perm != FieldPermission.HIDDEN) {
                        anyVisible = true;
                        break;
                    }
                }
                effective.put(fieldKey, anyVisible ? FieldPermission.READONLY : FieldPermission.HIDDEN);
            }
            return Collections.unmodifiableMap(effective);
        }

        if (participant.hasManualCc()) {
            // 仅通过人工抄送可见的旁路收件人执行最小权限：任意节点曾标记 HIDDEN 即剥离
            for (String fieldKey : allFieldKeys) {
                boolean hiddenAnywhere = false;
                for (Map<String, FieldPermission> nodePerms : matrix.values()) {
                    if (nodePerms != null && nodePerms.get(fieldKey) == FieldPermission.HIDDEN) {
                        hiddenAnywhere = true;
                        break;
                    }
                }
                effective.put(fieldKey, hiddenAnywhere ? FieldPermission.HIDDEN : FieldPermission.READONLY);
            }
            return Collections.unmodifiableMap(effective);
        }

        // 未匹配参与节点时的严格默认：全隐藏
        for (String fieldKey : allFieldKeys) {
            effective.put(fieldKey, FieldPermission.HIDDEN);
        }
        return Collections.unmodifiableMap(effective);
    }

    /**
     * 按个人参与身份仲裁规则剥离 {@code HIDDEN} 顶层与子表列字段。
     *
     * @param version     流程发布版本快照
     * @param participant 参与身份视图
     * @param formData    原始实例表单数据
     * @return 剥离隐藏字段后的全新表单数据副本
     */
    public Map<String, Object> maskForPersonalInstance(
            ProcessDefinitionVersion version,
            WorkflowParticipantView participant,
            Map<String, Object> formData
    ) {
        Map<String, FieldPermission> effective = computePersonalEffectivePermissions(version, participant);
        return fieldPermissionGuard.stripHiddenFields(effective, formData);
    }

    /**
     * 监控全量视角返回未剥离的深拷贝表单数据。
     *
     * @param formData 原始实例表单数据
     * @return 完整只读副本
     */
    public Map<String, Object> maskForMonitor(Map<String, Object> formData) {
        if (CollectionUtils.isEmpty(formData)) {
            return new LinkedHashMap<>();
        }
        return JsonUtil.deepClone(new LinkedHashMap<>(formData));
    }

    /**
     * 判定指定表单字段（或子表列 {@code subformKey.childKey}）在生效权限矩阵下是否处于 {@code HIDDEN} 状态。
     *
     * @param effectivePermissions 仲裁后的有效字段权限映射
     * @param fieldKey             字段路径（顶层键或 subformKey.childKey）
     * @return true 表示该字段（或其所属父子表整体）当前不可见
     */
    public static boolean isFieldHidden(Map<String, FieldPermission> effectivePermissions, String fieldKey) {
        if (CollectionUtils.isEmpty(effectivePermissions) || !StringUtils.hasText(fieldKey)) {
            return false;
        }
        String trimmed = fieldKey.trim();
        if (effectivePermissions.get(trimmed) == FieldPermission.HIDDEN) {
            return true;
        }
        int dotIdx = trimmed.indexOf('.');
        if (dotIdx > 0) {
            String parentKey = trimmed.substring(0, dotIdx);
            return effectivePermissions.get(parentKey) == FieldPermission.HIDDEN;
        }
        return false;
    }

    private static Set<String> collectRelatedNodeIds(
            ProcessDefinitionVersion version,
            WorkflowParticipantView participant
    ) {
        Set<String> nodes = new LinkedHashSet<>();
        if (participant.starter()) {
            WorkflowNode startNode = WorkflowNodePolicySupport.findStartNode(version.getGraph());
            if (startNode != null && StringUtils.hasText(startNode.getNodeId())) {
                nodes.add(startNode.getNodeId().trim());
            } else if (version.getFieldPermissions().containsKey("start")) {
                nodes.add("start");
            } else if (version.getFieldPermissions().containsKey("START")) {
                nodes.add("START");
            }
        }
        if (!CollectionUtils.isEmpty(participant.taskNodeIds())) {
            nodes.addAll(participant.taskNodeIds());
        }
        if (!CollectionUtils.isEmpty(participant.autoCcNodeIds())) {
            for (String ccNodeId : participant.autoCcNodeIds()) {
                // 自动抄送节点仅当其配置了非空独立矩阵时直接纳入；若未配矩阵且用户无其他节点关联则仍保留供判定
                if (version.getFieldPermissions().containsKey(ccNodeId) || nodes.isEmpty()) {
                    nodes.add(ccNodeId);
                }
            }
        }
        return nodes;
    }

    private static Set<String> collectAllFieldKeys(Map<String, Map<String, FieldPermission>> matrix) {
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, FieldPermission> nodePerms : matrix.values()) {
            if (!CollectionUtils.isEmpty(nodePerms)) {
                keys.addAll(nodePerms.keySet());
            }
        }
        return keys;
    }
}
