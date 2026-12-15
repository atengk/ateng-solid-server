package io.github.atengk.solid.ext.workflow.resolver;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.workflow.core.ConditionTreeEvaluator;
import io.github.atengk.boot.workflow.enums.AssigneeType;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.model.graph.AssigneeConfig;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.spi.AssigneeResolveContext;
import io.github.atengk.boot.workflow.spi.WorkflowAssigneeResolver;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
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
 * {@code ext-workflow} 全量选人安全解析器。
 * <p>
 * 覆写 {@link #supports(AssigneeType)} 接管底座全部 7 类选人方式（{@code USERS} / {@code ROLES} /
 * {@code DEPT_LEADER} / {@code REPORT_LINE} / {@code FORM_FIELD} / {@code STARTER} / {@code STARTER_SELECT}），
 * 所有结果均强制经由 {@link RemoteRecipientService} 核验同租户在职未删状态，
 * 并在 {@code STARTER_SELECT} 下执行预设候选池交集校验；解析为空时返回空集合交由底座
 * {@code EmptyAssigneePolicy}（默认 {@code FAIL_FAST}）阻断或兜底。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SolidWorkflowAssigneeResolver implements WorkflowAssigneeResolver {

    /**
     * 单节点一次展开的最大候选/受派人数保护上限
     */
    public static final int MAX_RESOLVED_USERS = 200;

    private static final int CANDIDATE_POOL_EXPAND_LIMIT = 1000;

    private final RemoteRecipientService remoteRecipientService;
    private final SolidExtWorkflowProperties properties;

    @Override
    public boolean supports(AssigneeType assigneeType) {
        if (assigneeType == null) {
            return false;
        }
        return switch (assigneeType) {
            case USERS, ROLES, DEPT_LEADER, REPORT_LINE, FORM_FIELD, STARTER, STARTER_SELECT -> true;
            case CUSTOM -> false;
        };
    }

    @Override
    public List<String> resolve(AssigneeResolveContext context) {
        if (context == null || context.getAssigneeConfig() == null || context.getAssigneeConfig().getType() == null) {
            return Collections.emptyList();
        }
        AssigneeType type = context.getAssigneeConfig().getType();
        if (type == AssigneeType.CUSTOM) {
            return Collections.emptyList();
        }
        Long tenantId = WorkflowContextSupport.parseNonNegativeLong(context.getTenantId());
        if (tenantId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "选人解析缺少合法租户标识");
        }
        AssigneeConfig config = context.getAssigneeConfig();
        return switch (type) {
            case USERS -> toStringIds(filterActiveUsers(tenantId, parsePositiveIds(config.getValues()), MAX_RESOLVED_USERS));
            case FORM_FIELD -> resolveFromFormField(tenantId, context, config);
            case STARTER -> resolveStarter(tenantId, context.getStarterId());
            case STARTER_SELECT -> resolveStarterSelect(tenantId, context, config);
            case ROLES -> toStringIds(remoteRecipientService.resolveActiveUserIdsByRoleIds(
                    tenantId, parsePositiveIds(config.getValues()), MAX_RESOLVED_USERS));
            case DEPT_LEADER -> resolveDeptLeader(tenantId, context, config);
            case REPORT_LINE -> resolveReportLine(tenantId, context, config);
            case CUSTOM -> Collections.emptyList();
        };
    }

    /**
     * 在流程发起或重提前置阶段显式核验所有已填写的 {@code STARTER_SELECT} 自选审批人是否合法，
     * 防止越过候选池或填入离职/跨租户人员标识。
     *
     * @param tenantId                 工作租户主键
     * @param graph                    流程图定义
     * @param starterSelectedAssignees 发起人自选审批人映射
     */
    public void validateStarterSelectedAssignees(
            Long tenantId,
            ProcessGraph graph,
            Map<String, List<String>> starterSelectedAssignees
    ) {
        if (graph == null || CollectionUtils.isEmpty(graph.getNodes()) || CollectionUtils.isEmpty(starterSelectedAssignees)) {
            return;
        }
        for (WorkflowNode node : graph.getNodes()) {
            if (node == null || !StringUtils.hasText(node.getNodeId()) || node.getAssigneeConfig() == null) {
                continue;
            }
            if ((node.getNodeType() != WorkflowNodeType.USER_TASK && node.getNodeType() != WorkflowNodeType.CC_TASK)
                    || node.getAssigneeConfig().getType() != AssigneeType.STARTER_SELECT) {
                continue;
            }
            List<String> selectedRaw = starterSelectedAssignees.get(node.getNodeId().trim());
            if (!CollectionUtils.isEmpty(selectedRaw)) {
                validateStarterSelectSelection(tenantId, node.getNodeId(), selectedRaw, node.getAssigneeConfig());
            }
        }
    }

    /**
     * 核验给定用户主键集合是否全部在指定工作租户内正常启用且未删除（用于转办、人工抄送、强制改派前置校验）。
     *
     * @param tenantId 工作租户主键
     * @param userIds  待校验用户主键集合
     */
    public void assertActiveUsersInTenant(Long tenantId, Collection<Long> userIds) {
        if (CollectionUtils.isEmpty(userIds)) {
            throw new BusinessException(ExtWorkflowResultCode.ASSIGNEE_NOT_ACTIVE_IN_TENANT, "目标用户列表不能为空");
        }
        List<Long> ordered = new ArrayList<>(new LinkedHashSet<>(userIds));
        for (Long userId : ordered) {
            if (userId == null || userId <= 0L) {
                throw new BusinessException(ExtWorkflowResultCode.ASSIGNEE_NOT_ACTIVE_IN_TENANT, "存在非法用户标识");
            }
        }
        List<Long> active = remoteRecipientService.resolveActiveUserIdsByUserIds(
                tenantId, ordered, Math.max(MAX_RESOLVED_USERS, ordered.size() + 10));
        Set<Long> activeSet = new HashSet<>(active != null ? active : Collections.emptyList());
        if (activeSet.size() != ordered.size() || !activeSet.containsAll(ordered)) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ASSIGNEE_NOT_ACTIVE_IN_TENANT,
                    "目标处理人或抄送人在当前租户不存在、已停用或已删除"
            );
        }
    }

    private List<String> resolveFromFormField(Long tenantId, AssigneeResolveContext context, AssigneeConfig config) {
        if (!StringUtils.hasText(config.getFormField()) || CollectionUtils.isEmpty(context.getFormData())) {
            return Collections.emptyList();
        }
        Object rawValue = ConditionTreeEvaluator.traverseMap(context.getFormData(), config.getFormField().trim());
        List<Long> ids = extractUserIdsFromObject(rawValue);
        return toStringIds(filterActiveUsers(tenantId, ids, MAX_RESOLVED_USERS));
    }

    private List<String> resolveStarter(Long tenantId, String starterIdRaw) {
        Long starterId = WorkflowContextSupport.parsePositiveLong(starterIdRaw);
        if (starterId == null) {
            return Collections.emptyList();
        }
        return toStringIds(filterActiveUsers(tenantId, List.of(starterId), 1));
    }

    private List<String> resolveStarterSelect(Long tenantId, AssigneeResolveContext context, AssigneeConfig config) {
        if (context.getNode() == null
                || !StringUtils.hasText(context.getNode().getNodeId())
                || CollectionUtils.isEmpty(context.getStarterSelectedAssignees())) {
            return Collections.emptyList();
        }
        String nodeId = context.getNode().getNodeId().trim();
        List<String> selectedRaw = context.getStarterSelectedAssignees().get(nodeId);
        if (CollectionUtils.isEmpty(selectedRaw)) {
            return Collections.emptyList();
        }
        return validateStarterSelectSelection(tenantId, nodeId, selectedRaw, config);
    }

    private List<String> validateStarterSelectSelection(
            Long tenantId,
            String nodeId,
            List<String> selectedRaw,
            AssigneeConfig config
    ) {
        List<Long> selectedIds = new ArrayList<>(selectedRaw.size());
        for (String raw : selectedRaw) {
            Long parsed = WorkflowContextSupport.parsePositiveLong(raw);
            if (parsed == null) {
                throw new BusinessException(
                        ExtWorkflowResultCode.STARTER_SELECTED_ASSIGNEE_INVALID,
                        "节点 [" + nodeId + "] 发起人自选审批人包含非法用户标识"
                );
            }
            if (!selectedIds.contains(parsed)) {
                selectedIds.add(parsed);
            }
        }
        if (selectedIds.isEmpty()) {
            return Collections.emptyList();
        }

        // 1. 若节点配置了候选池（values 或 params.candidateType + candidateIds），必须校验严格落入候选交集
        Set<Long> candidatePool = resolveCandidatePool(tenantId, config);
        if (candidatePool != null) {
            for (Long selectedId : selectedIds) {
                if (!candidatePool.contains(selectedId)) {
                    throw new BusinessException(
                            ExtWorkflowResultCode.STARTER_SELECTED_ASSIGNEE_INVALID,
                            "节点 [" + nodeId + "] 自选审批人超出预设允许候选范围"
                    );
                }
            }
        }

        // 2. 强制核验全部自选人员在当前租户处于正常在职启用状态
        List<Long> active = filterActiveUsers(tenantId, selectedIds, Math.max(MAX_RESOLVED_USERS, selectedIds.size() + 5));
        Set<Long> activeSet = new HashSet<>(active);
        if (activeSet.size() != selectedIds.size() || !activeSet.containsAll(selectedIds)) {
            throw new BusinessException(
                    ExtWorkflowResultCode.STARTER_SELECTED_ASSIGNEE_INVALID,
                    "节点 [" + nodeId + "] 自选审批人在当前租户不存在或已停用"
            );
        }
        return toStringIds(selectedIds);
    }

    private Set<Long> resolveCandidatePool(Long tenantId, AssigneeConfig config) {
        if (config == null) {
            return null;
        }
        Map<String, Object> params = config.getParams() != null ? config.getParams() : Collections.emptyMap();
        String candidateType = WorkflowContextSupport.trimToNull(stringParam(params, "candidateType"));
        List<Long> candidateIds = extractIdsFromParam(params.get("candidateIds"));
        if (candidateIds.isEmpty()) {
            candidateIds = parsePositiveIds(config.getValues());
        }
        if (candidateIds.isEmpty() && candidateType == null) {
            return null;
        }
        if (candidateType == null || "USER".equalsIgnoreCase(candidateType) || "USERS".equalsIgnoreCase(candidateType)) {
            List<Long> active = filterActiveUsers(tenantId, candidateIds, CANDIDATE_POOL_EXPAND_LIMIT);
            return new LinkedHashSet<>(active);
        }
        if ("ROLE".equalsIgnoreCase(candidateType) || "ROLES".equalsIgnoreCase(candidateType)) {
            List<Long> active = remoteRecipientService.resolveActiveUserIdsByRoleIds(
                    tenantId, candidateIds, CANDIDATE_POOL_EXPAND_LIMIT);
            return new LinkedHashSet<>(active != null ? active : Collections.emptyList());
        }
        if ("DEPT".equalsIgnoreCase(candidateType) || "DEPTS".equalsIgnoreCase(candidateType)) {
            List<Long> active = remoteRecipientService.resolveActiveUserIdsByDeptIds(
                    tenantId, candidateIds, CANDIDATE_POOL_EXPAND_LIMIT);
            return new LinkedHashSet<>(active != null ? active : Collections.emptyList());
        }
        return Collections.emptySet();
    }

    private List<String> resolveDeptLeader(Long tenantId, AssigneeResolveContext context, AssigneeConfig config) {
        Map<String, Object> params = config.getParams() != null ? config.getParams() : Collections.emptyMap();
        boolean skipSelf = booleanParam(params, "skipSelf", true);
        boolean skipEmptyUpward = booleanParam(params, "skipEmptyUpward", true);
        Long starterId = WorkflowContextSupport.parsePositiveLong(context.getStarterId());

        List<Long> specifiedDepts = parsePositiveIds(config.getValues());
        if (!specifiedDepts.isEmpty()) {
            return resolveSpecifiedDeptLeader(tenantId, specifiedDepts.get(0), starterId, skipSelf, skipEmptyUpward);
        }

        if (starterId == null) {
            return Collections.emptyList();
        }
        int fetchDepth = skipEmptyUpward ? properties.resolveEffectiveMaxReportLineDepth() : 2;
        List<Long> leaders = remoteRecipientService.resolveReportingLineLeaderIds(
                tenantId, starterId, fetchDepth, skipSelf, skipEmptyUpward);
        if (CollectionUtils.isEmpty(leaders)) {
            return Collections.emptyList();
        }
        return List.of(String.valueOf(leaders.get(0)));
    }

    private List<String> resolveSpecifiedDeptLeader(
            Long tenantId,
            Long startDeptId,
            Long starterId,
            boolean skipSelf,
            boolean skipEmptyUpward
    ) {
        Long directLeader = remoteRecipientService.resolveDeptLeaderUserId(tenantId, startDeptId);
        if (directLeader != null && (!skipSelf || !Objects.equals(directLeader, starterId))) {
            return List.of(String.valueOf(directLeader));
        }
        boolean hitSelf = directLeader != null && Objects.equals(directLeader, starterId);
        if (!hitSelf && !skipEmptyUpward) {
            return Collections.emptyList();
        }

        Map<Long, RecipientDeptOptionDTO> deptIndex = indexDeptTree(remoteRecipientService.listActiveDeptOptions(tenantId));
        RecipientDeptOptionDTO current = deptIndex.get(startDeptId);
        if (current == null) {
            return Collections.emptyList();
        }
        Set<Long> visited = new HashSet<>();
        visited.add(startDeptId);
        Long parentId = current.getParentId();
        int maxHops = properties.resolveEffectiveMaxReportLineDepth();
        for (int hop = 0; hop < maxHops && parentId != null && parentId > 0L && visited.add(parentId); hop++) {
            Long candidate = remoteRecipientService.resolveDeptLeaderUserId(tenantId, parentId);
            if (candidate != null) {
                if (skipSelf && Objects.equals(candidate, starterId)) {
                    RecipientDeptOptionDTO parentDept = deptIndex.get(parentId);
                    parentId = parentDept != null ? parentDept.getParentId() : null;
                    continue;
                }
                return List.of(String.valueOf(candidate));
            }
            if (!skipEmptyUpward) {
                return Collections.emptyList();
            }
            RecipientDeptOptionDTO parentDept = deptIndex.get(parentId);
            parentId = parentDept != null ? parentDept.getParentId() : null;
        }
        return Collections.emptyList();
    }

    private List<String> resolveReportLine(Long tenantId, AssigneeResolveContext context, AssigneeConfig config) {
        int maxAllowed = properties.resolveEffectiveMaxReportLineDepth();
        int level = config.getLevel() != null ? config.getLevel() : 1;
        if (level < 1 || level > maxAllowed) {
            throw new BusinessException(
                    ExtWorkflowResultCode.REPORT_LINE_DEPTH_EXCEEDED,
                    "汇报线解析层级 [" + level + "] 超出系统允许范围 [1 ~ " + maxAllowed + "]"
            );
        }
        Long starterId = WorkflowContextSupport.parsePositiveLong(context.getStarterId());
        if (starterId == null) {
            return Collections.emptyList();
        }
        Map<String, Object> params = config.getParams() != null ? config.getParams() : Collections.emptyMap();
        boolean skipSelf = booleanParam(params, "skipSelf", true);
        boolean skipEmptyUpward = booleanParam(params, "skipEmptyUpward", true);
        String mode = WorkflowContextSupport.trimToNull(stringParam(params, "mode"));
        boolean chainMode = "CHAIN".equalsIgnoreCase(mode);

        List<Long> leaders = remoteRecipientService.resolveReportingLineLeaderIds(
                tenantId, starterId, level, skipSelf, skipEmptyUpward);
        if (CollectionUtils.isEmpty(leaders)) {
            return Collections.emptyList();
        }
        if (chainMode) {
            return toStringIds(leaders);
        }
        // 默认 NTH 模式仅精准取第 N 级直管，避免误把中间层级全部塞入同一审批节点
        if (leaders.size() < level) {
            return Collections.emptyList();
        }
        return List.of(String.valueOf(leaders.get(level - 1)));
    }

    private List<Long> filterActiveUsers(Long tenantId, List<Long> ids, int limit) {
        if (CollectionUtils.isEmpty(ids) || limit <= 0) {
            return Collections.emptyList();
        }
        List<Long> result = remoteRecipientService.resolveActiveUserIdsByUserIds(tenantId, ids, limit);
        return result != null ? result : Collections.emptyList();
    }

    private static Map<Long, RecipientDeptOptionDTO> indexDeptTree(List<RecipientDeptOptionDTO> roots) {
        if (CollectionUtils.isEmpty(roots)) {
            return Collections.emptyMap();
        }
        Map<Long, RecipientDeptOptionDTO> index = new HashMap<>();
        collectDeptNodes(roots, index);
        return index;
    }

    private static void collectDeptNodes(
            List<RecipientDeptOptionDTO> nodes,
            Map<Long, RecipientDeptOptionDTO> index
    ) {
        if (CollectionUtils.isEmpty(nodes)) {
            return;
        }
        for (RecipientDeptOptionDTO node : nodes) {
            if (node == null || node.getId() == null) {
                continue;
            }
            index.put(node.getId(), node);
            collectDeptNodes(node.getChildren(), index);
        }
    }

    private static List<Long> parsePositiveIds(Collection<String> rawValues) {
        if (CollectionUtils.isEmpty(rawValues)) {
            return Collections.emptyList();
        }
        Set<Long> ordered = new LinkedHashSet<>(rawValues.size());
        for (String item : rawValues) {
            Long parsed = WorkflowContextSupport.parsePositiveLong(item);
            if (parsed != null) {
                ordered.add(parsed);
            }
        }
        return ordered.isEmpty() ? Collections.emptyList() : new ArrayList<>(ordered);
    }

    private static List<Long> extractUserIdsFromObject(Object value) {
        if (value == null) {
            return Collections.emptyList();
        }
        Set<Long> ordered = new LinkedHashSet<>();
        if (value instanceof Collection<?> col) {
            for (Object item : col) {
                collectSingleUserId(item, ordered);
            }
        } else if (value instanceof String str) {
            for (String part : str.split(",")) {
                Long parsed = WorkflowContextSupport.parsePositiveLong(part);
                if (parsed != null) {
                    ordered.add(parsed);
                }
            }
        } else {
            collectSingleUserId(value, ordered);
        }
        return ordered.isEmpty() ? Collections.emptyList() : new ArrayList<>(ordered);
    }

    private static void collectSingleUserId(Object item, Set<Long> target) {
        if (item == null) {
            return;
        }
        if (item instanceof Map<?, ?> map) {
            Object candidate = map.containsKey("userId")
                    ? map.get("userId")
                    : (map.containsKey("id") ? map.get("id") : map.get("value"));
            if (candidate != null) {
                Long parsed = WorkflowContextSupport.parsePositiveLong(String.valueOf(candidate));
                if (parsed != null) {
                    target.add(parsed);
                }
            }
            return;
        }
        Long parsed = WorkflowContextSupport.parsePositiveLong(String.valueOf(item));
        if (parsed != null) {
            target.add(parsed);
        }
    }

    private static List<Long> extractIdsFromParam(Object paramVal) {
        if (paramVal == null) {
            return Collections.emptyList();
        }
        return extractUserIdsFromObject(paramVal);
    }

    private static List<String> toStringIds(List<Long> ids) {
        if (CollectionUtils.isEmpty(ids)) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>(ids.size());
        for (Long id : ids) {
            if (id != null && id > 0L) {
                result.add(String.valueOf(id));
            }
        }
        return result;
    }

    private static boolean booleanParam(Map<String, Object> params, String key, boolean defaultVal) {
        Object val = params.get(key);
        if (val == null) {
            return defaultVal;
        }
        if (val instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(val).trim().toLowerCase(Locale.ROOT);
        if ("true".equals(text) || "1".equals(text)) {
            return true;
        }
        if ("false".equals(text) || "0".equals(text)) {
            return false;
        }
        return defaultVal;
    }

    private static String stringParam(Map<String, Object> params, String key) {
        Object val = params.get(key);
        return val != null ? String.valueOf(val) : null;
    }
}
