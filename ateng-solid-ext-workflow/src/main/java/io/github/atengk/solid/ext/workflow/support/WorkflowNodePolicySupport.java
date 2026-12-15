package io.github.atengk.solid.ext.workflow.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.model.domain.TaskHistory;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.model.vo.ReturnableNodeVO;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 流程节点动作策略（驳回 / 退回范围 / 转办 / 抄送）与 {@code START} 节点发起人范围校验器。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class WorkflowNodePolicySupport {

    private static final int SCOPE_CHECK_LIMIT = 5000;

    private final RemoteRecipientService remoteRecipientService;

    /**
     * 解析人工节点扩展属性 {@code properties} 中的动作策略（缺省全开放，退回默认 {@code ANY_PASSED}）。
     *
     * @param node 流程图节点模型
     * @return 解析后的不可变动作策略
     */
    public static WorkflowNodeActionPolicy parseActionPolicy(WorkflowNode node) {
        Map<String, Object> props = node != null && node.getProperties() != null
                ? node.getProperties()
                : Collections.emptyMap();
        boolean allowReject = readBoolean(props.get("allowReject"), true);
        boolean allowReturn = readBoolean(props.get("allowReturn"), true);
        WorkflowReturnScope returnScope = WorkflowReturnScope.fromCode(
                props.get("returnScope") != null ? String.valueOf(props.get("returnScope")) : null
        );
        boolean allowTransfer = readBoolean(props.get("allowTransfer"), true);
        boolean allowCc = readBoolean(props.get("allowCc"), true);
        return new WorkflowNodeActionPolicy(allowReject, allowReturn, returnScope, allowTransfer, allowCc);
    }

    /**
     * 校验指定节点当前配置是否允许执行对应审批动作（不允许时抛出 {@code 120010}）。
     *
     * @param node       当前人工节点
     * @param actionType 请求执行的动作类型
     */
    public void assertActionAllowed(WorkflowNode node, WorkflowActionType actionType) {
        if (actionType == null) {
            return;
        }
        WorkflowNodeActionPolicy policy = parseActionPolicy(node);
        switch (actionType) {
            case REJECT -> {
                if (!policy.allowReject()) {
                    throw new BusinessException(ExtWorkflowResultCode.NODE_ACTION_DISABLED, "当前节点禁止执行驳回操作");
                }
            }
            case RETURN -> {
                if (!policy.allowReturn()) {
                    throw new BusinessException(ExtWorkflowResultCode.NODE_ACTION_DISABLED, "当前节点禁止执行退回操作");
                }
            }
            case TRANSFER -> {
                if (!policy.allowTransfer()) {
                    throw new BusinessException(ExtWorkflowResultCode.NODE_ACTION_DISABLED, "当前节点禁止执行转办操作");
                }
            }
            case CC -> {
                if (!policy.allowCc()) {
                    throw new BusinessException(ExtWorkflowResultCode.NODE_ACTION_DISABLED, "当前节点禁止执行人工抄送操作");
                }
            }
            default -> {
                // APPROVE / START / SUBMIT 等动作不受此开关限制
            }
        }
    }

    /**
     * 按当前节点 {@code allowReturn} 与 {@code returnScope}（{@code ANY_PASSED} / {@code PREVIOUS} / {@code START}）
     * 过滤底层返回的可退回节点集合。
     *
     * @param currentNode           当前审批任务所在节点
     * @param engineReturnableNodes 底座返回的可退回前置节点列表
     * @param histories             实例完整流转历史记录
     * @return 受节点策略约束后的合法可退回节点列表
     */
    public List<ReturnableNodeVO> filterReturnableNodes(
            WorkflowNode currentNode,
            List<ReturnableNodeVO> engineReturnableNodes,
            List<TaskHistory> histories
    ) {
        WorkflowNodeActionPolicy policy = parseActionPolicy(currentNode);
        if (!policy.allowReturn() || CollectionUtils.isEmpty(engineReturnableNodes)) {
            return Collections.emptyList();
        }
        return switch (policy.returnScope()) {
            case ANY_PASSED -> List.copyOf(engineReturnableNodes);
            case START -> engineReturnableNodes.stream()
                    .filter(item -> item != null && item.getNodeType() == WorkflowNodeType.START)
                    .toList();
            case PREVIOUS -> filterPreviousReturnable(currentNode, engineReturnableNodes, histories);
        };
    }

    /**
     * 校验退回操作请求的目标节点是否仍在当前节点策略允许范围内，超界时抛出 {@code 120010}。
     *
     * @param currentNode           当前审批任务所在节点
     * @param targetNodeId          目标退回节点标识
     * @param engineReturnableNodes 底座返回的可退回前置节点列表
     * @param histories             实例完整流转历史记录
     */
    public void assertReturnTargetAllowed(
            WorkflowNode currentNode,
            String targetNodeId,
            List<ReturnableNodeVO> engineReturnableNodes,
            List<TaskHistory> histories
    ) {
        WorkflowNodeActionPolicy policy = parseActionPolicy(currentNode);
        if (!policy.allowReturn()) {
            throw new BusinessException(ExtWorkflowResultCode.NODE_ACTION_DISABLED, "当前节点禁止执行退回操作");
        }
        if (!StringUtils.hasText(targetNodeId)) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "退回目标节点标识不能为空");
        }
        List<ReturnableNodeVO> allowed = filterReturnableNodes(currentNode, engineReturnableNodes, histories);
        String trimmedTarget = targetNodeId.trim();
        boolean matched = allowed.stream()
                .anyMatch(item -> item != null && Objects.equals(item.getNodeId(), trimmedTarget));
        if (!matched) {
            throw new BusinessException(
                    ExtWorkflowResultCode.NODE_ACTION_DISABLED,
                    "目标节点 [" + trimmedTarget + "] 不在当前节点允许的退回范围内（" + policy.returnScope() + "）"
            );
        }
    }

    /**
     * 判定指定用户是否具备流程 {@code START} 节点配置的发起资格（{@code ALL} / {@code DEPT} / {@code ROLE}）。
     *
     * @param tenantId      工作租户主键
     * @param starterUserId 发起人用户主键
     * @param graph         流程图定义
     * @return true 表示允许发起
     */
    public boolean isStarterAllowed(Long tenantId, Long starterUserId, ProcessGraph graph) {
        if (tenantId == null || starterUserId == null || starterUserId <= 0L) {
            return false;
        }
        WorkflowNode startNode = findStartNode(graph);
        if (startNode == null || CollectionUtils.isEmpty(startNode.getProperties())) {
            return true;
        }
        Object rawScopeType = startNode.getProperties().get("starterScopeType");
        String scopeType = rawScopeType != null
                ? String.valueOf(rawScopeType).trim().toUpperCase(Locale.ROOT)
                : "ALL";
        if (scopeType.isEmpty() || "ALL".equals(scopeType)) {
            return true;
        }
        List<Long> scopeIds = parseLongList(startNode.getProperties().get("starterScopeIds"));
        if (scopeIds.isEmpty()) {
            return false;
        }
        if ("DEPT".equals(scopeType)) {
            List<Long> matched = remoteRecipientService.resolveActiveUserIdsByDeptIds(tenantId, scopeIds, SCOPE_CHECK_LIMIT);
            return matched != null && matched.contains(starterUserId);
        }
        if ("ROLE".equals(scopeType)) {
            List<Long> matched = remoteRecipientService.resolveActiveUserIdsByRoleIds(tenantId, scopeIds, SCOPE_CHECK_LIMIT);
            return matched != null && matched.contains(starterUserId);
        }
        return false;
    }

    /**
     * 强校验发起人是否落入流程 {@code START} 节点允许范围，否则抛出 {@code 120007}。
     *
     * @param tenantId      工作租户主键
     * @param starterUserId 发起人用户主键
     * @param graph         流程图定义
     */
    public void assertStarterAllowed(Long tenantId, Long starterUserId, ProcessGraph graph) {
        if (!isStarterAllowed(tenantId, starterUserId, graph)) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_STARTER_SCOPE_DENIED);
        }
    }

    /**
     * 按节点标识从流程图中查找节点模型。
     *
     * @param graph  流程图定义
     * @param nodeId 节点标识
     * @return 节点模型，未命中返回 {@code null}
     */
    public static WorkflowNode findNodeById(ProcessGraph graph, String nodeId) {
        if (graph == null || CollectionUtils.isEmpty(graph.getNodes()) || !StringUtils.hasText(nodeId)) {
            return null;
        }
        String trimmed = nodeId.trim();
        for (WorkflowNode node : graph.getNodes()) {
            if (node != null && Objects.equals(trimmed, node.getNodeId())) {
                return node;
            }
        }
        return null;
    }

    /**
     * 查找流程图唯一的 {@code START} 节点模型。
     *
     * @param graph 流程图定义
     * @return START 节点，未命中返回 {@code null}
     */
    public static WorkflowNode findStartNode(ProcessGraph graph) {
        if (graph == null || CollectionUtils.isEmpty(graph.getNodes())) {
            return null;
        }
        for (WorkflowNode node : graph.getNodes()) {
            if (node != null && node.getNodeType() == WorkflowNodeType.START) {
                return node;
            }
        }
        return null;
    }

    private static List<ReturnableNodeVO> filterPreviousReturnable(
            WorkflowNode currentNode,
            List<ReturnableNodeVO> engineReturnableNodes,
            List<TaskHistory> histories
    ) {
        String currentNodeId = currentNode != null ? currentNode.getNodeId() : null;
        Map<String, ReturnableNodeVO> userTaskCandidates = new HashMap<>();
        ReturnableNodeVO startNode = null;
        for (ReturnableNodeVO item : engineReturnableNodes) {
            if (item == null || !StringUtils.hasText(item.getNodeId())) {
                continue;
            }
            if (item.getNodeType() == WorkflowNodeType.START) {
                startNode = item;
            } else if (item.getNodeType() == WorkflowNodeType.USER_TASK
                    && !Objects.equals(item.getNodeId(), currentNodeId)) {
                userTaskCandidates.put(item.getNodeId(), item);
            }
        }

        // 1. 若存在流转历史，逆序查找最近一次真实通过的 USER_TASK 节点作为上一审批节点
        if (!CollectionUtils.isEmpty(histories) && !userTaskCandidates.isEmpty()) {
            for (int i = histories.size() - 1; i >= 0; i--) {
                TaskHistory history = histories.get(i);
                if (history == null || history.getActionType() != WorkflowActionType.APPROVE) {
                    continue;
                }
                ReturnableNodeVO matched = userTaskCandidates.get(history.getNodeId());
                if (matched != null) {
                    return List.of(matched);
                }
            }
        }

        // 2. 若无历史命中（或首位审批节点之后无其他已通过人工节点），回落最后一个非当前的候选人工节点或 START 节点
        if (!userTaskCandidates.isEmpty()) {
            ReturnableNodeVO lastUserTask = null;
            for (ReturnableNodeVO item : engineReturnableNodes) {
                if (item != null && userTaskCandidates.containsKey(item.getNodeId())) {
                    lastUserTask = item;
                }
            }
            if (lastUserTask != null) {
                return List.of(lastUserTask);
            }
        }
        return startNode != null ? List.of(startNode) : Collections.emptyList();
    }

    private static List<Long> parseLongList(Object raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        Set<Long> ordered = new LinkedHashSet<>();
        if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                if (item != null) {
                    Long parsed = WorkflowContextSupport.parsePositiveLong(String.valueOf(item));
                    if (parsed != null) {
                        ordered.add(parsed);
                    }
                }
            }
        } else if (raw instanceof String str) {
            for (String part : str.split(",")) {
                Long parsed = WorkflowContextSupport.parsePositiveLong(part);
                if (parsed != null) {
                    ordered.add(parsed);
                }
            }
        } else {
            Long parsed = WorkflowContextSupport.parsePositiveLong(String.valueOf(raw));
            if (parsed != null) {
                ordered.add(parsed);
            }
        }
        return ordered.isEmpty() ? Collections.emptyList() : new ArrayList<>(ordered);
    }

    private static boolean readBoolean(Object raw, boolean defaultValue) {
        if (raw == null) {
            return defaultValue;
        }
        if (raw instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        if ("true".equals(text) || "1".equals(text)) {
            return true;
        }
        if ("false".equals(text) || "0".equals(text)) {
            return false;
        }
        return defaultValue;
    }

    /**
     * 节点级可退回范围策略枚举。
     */
    public enum WorkflowReturnScope {
        /**
         * 允许退回至任意前置已过节点（含 START）
         */
        ANY_PASSED,

        /**
         * 仅允许退回至最邻近的前置人工审批节点（无前置审批任务则退回 START）
         */
        PREVIOUS,

        /**
         * 仅允许退回至发起节点 START
         */
        START;

        /**
         * 解析可退回范围编码（默认 {@link #ANY_PASSED}）。
         *
         * @param code 范围编码
         * @return 枚举实例
         */
        public static WorkflowReturnScope fromCode(String code) {
            if (!StringUtils.hasText(code)) {
                return ANY_PASSED;
            }
            String upper = code.trim().toUpperCase(Locale.ROOT);
            for (WorkflowReturnScope value : values()) {
                if (value.name().equals(upper)) {
                    return value;
                }
            }
            return ANY_PASSED;
        }
    }

    /**
     * 人工审批节点操作权限配置快照。
     *
     * @param allowReject   是否允许驳回终止
     * @param allowReturn   是否允许退回前置节点
     * @param returnScope   允许退回的目标范围约束
     * @param allowTransfer 是否允许转办给其他在职人员
     * @param allowCc       是否允许人工加抄送
     */
    public record WorkflowNodeActionPolicy(
            boolean allowReject,
            boolean allowReturn,
            WorkflowReturnScope returnScope,
            boolean allowTransfer,
            boolean allowCc
    ) {
    }
}
