package io.github.atengk.solid.ext.workflow.service;

import io.github.atengk.boot.workflow.enums.AssigneeType;
import io.github.atengk.boot.workflow.enums.ProcessDefinitionStatus;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.enums.WorkflowTaskStatus;
import io.github.atengk.boot.workflow.model.domain.ExecutionToken;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.TaskHistory;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.model.graph.AssigneeConfig;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.model.vo.CcRecordVO;
import io.github.atengk.boot.workflow.model.vo.ProcessDefinitionVO;
import io.github.atengk.boot.workflow.model.vo.ProcessDefinitionVersionVO;
import io.github.atengk.boot.workflow.model.vo.ProcessInstanceVO;
import io.github.atengk.boot.workflow.model.vo.TaskHistoryVO;
import io.github.atengk.boot.workflow.model.vo.WorkflowTaskVO;
import io.github.atengk.boot.workflow.properties.WorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.enums.WorkflowCategoryEnum;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.vo.WorkflowAvailableDefinitionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowCcRecordVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowDefinitionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowDefinitionVersionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowTaskHistoryVO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工作流视图装配与批量用户姓名/离职状态防 N+1 归并工具服务。
 * <p>
 * 统一将底座携带 {@code NumericLongSerializer} 的内部模型转换为上层纯净字符串雪花主键 VO，
 * 批量查人失败或离职用户统一平滑降级展示 {@code #<userId>} 并在监控视角精准标注 {@code assigneeInactive}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class WorkflowViewAssembler {

    private final ObjectProvider<RemoteRecipientService> recipientServiceProvider;
    private final ObjectProvider<WorkflowProperties> workflowPropertiesProvider;

    /**
     * 判断当前全局底座是否显式开放 SpEL 条件求值能力。
     *
     * @return true 表示允许 SpEL 表达式
     */
    public boolean isSpelEnabled() {
        WorkflowProperties props = workflowPropertiesProvider.getIfAvailable();
        return props != null && props.getCondition() != null && props.getCondition().isSpelEnabled();
    }

    /**
     * 批量根据原始用户标识集合拉取当前工作租户内在职启用用户信息（零 N+1 查询，仅返回活跃未删成员）。
     *
     * @param tenantId   工作租户主键
     * @param rawUserIds 原始用户 ID 字符串集合
     * @return 用户主键到 {@link RecipientUserDTO} 的只读映射
     */
    public Map<Long, RecipientUserDTO> fetchActiveUsersMap(Long tenantId, Collection<String> rawUserIds) {
        if (tenantId == null || CollectionUtils.isEmpty(rawUserIds)) {
            return Collections.emptyMap();
        }
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (String raw : rawUserIds) {
            Long parsed = WorkflowContextSupport.parsePositiveLong(raw);
            if (parsed != null) {
                uniqueIds.add(parsed);
            }
        }
        if (uniqueIds.isEmpty()) {
            return Collections.emptyMap();
        }
        RemoteRecipientService recipientService = recipientServiceProvider.getIfAvailable();
        if (recipientService == null) {
            return Collections.emptyMap();
        }
        try {
            List<Long> idList = new ArrayList<>(uniqueIds);
            // 先通过活跃用户契约收敛在职未删主键，防止 listUsersByIds 含历史停用用户干扰失联待办判定
            List<Long> activeIds = recipientService.resolveActiveUserIdsByUserIds(tenantId, idList, idList.size());
            if (CollectionUtils.isEmpty(activeIds)) {
                return Collections.emptyMap();
            }
            List<RecipientUserDTO> users = recipientService.listUsersByIds(tenantId, activeIds);
            if (CollectionUtils.isEmpty(users)) {
                return Collections.emptyMap();
            }
            Set<Long> activeIdSet = new HashSet<>(activeIds);
            Map<Long, RecipientUserDTO> map = new HashMap<>(users.size() * 2);
            for (RecipientUserDTO user : users) {
                if (user != null && user.getUserId() != null && activeIdSet.contains(user.getUserId())) {
                    map.put(user.getUserId(), user);
                }
            }
            return map;
        } catch (RuntimeException ex) {
            log.warn("批量解析工作流用户姓名降级回退: tenantId={}, userCount={}, err={}",
                    tenantId, uniqueIds.size(), ex.getMessage());
            return Collections.emptyMap();
        }
    }

    /**
     * 基于批量用户信息表解析可读姓名；已离职/停用或不存在用户统一平滑降级为 {@code #<userId>}。
     *
     * @param rawUserId 原始用户标识字符串
     * @param userMap   活跃用户索引映射
     * @return 展示姓名或降级标识
     */
    public String resolveUserDisplayName(String rawUserId, Map<Long, RecipientUserDTO> userMap) {
        if (!StringUtils.hasText(rawUserId)) {
            return null;
        }
        String trimmed = rawUserId.trim();
        Long userId = WorkflowContextSupport.parsePositiveLong(trimmed);
        if (userId == null) {
            return trimmed;
        }
        RecipientUserDTO dto = userMap != null ? userMap.get(userId) : null;
        if (dto == null) {
            return "#" + userId;
        }
        if (StringUtils.hasText(dto.getNickname())) {
            return dto.getNickname().trim();
        }
        if (StringUtils.hasText(dto.getUsername())) {
            return dto.getUsername().trim();
        }
        return "#" + userId;
    }

    /**
     * 判断给定用户在批量活跃用户映射中是否已处于停用/离职或不存在状态（仅在 {@code userMap != null} 时判别）。
     *
     * @param rawUserId     受派人原始标识
     * @param activeUserMap 当前工作租户活跃用户映射
     * @return true 表示该受派人在租户内已失效或非活跃成员
     */
    public boolean isUserInactive(String rawUserId, Map<Long, RecipientUserDTO> activeUserMap) {
        if (activeUserMap == null) {
            return false;
        }
        Long userId = WorkflowContextSupport.parsePositiveLong(rawUserId);
        if (userId == null) {
            return false;
        }
        return !activeUserMap.containsKey(userId);
    }

    /**
     * 将流程定义视图与可选乐观锁版本号装配为上层纯字符串主键 VO。
     *
     * @param source  底座流程定义视图
     * @param version 数据库实体持有的当前乐观锁版本
     * @return {@link WorkflowDefinitionVO}
     */
    public WorkflowDefinitionVO toDefinitionVO(ProcessDefinitionVO source, Integer version) {
        if (source == null) {
            return null;
        }
        return WorkflowDefinitionVO.builder()
                .id(source.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(source.getTenantId()))
                .processKey(source.getProcessKey())
                .name(source.getName())
                .category(source.getCategory())
                .categoryLabel(resolveCategoryLabel(source.getCategory()))
                .status(source.getStatus())
                .statusLabel(resolveDefinitionStatusLabel(source.getStatus()))
                .latestVersion(source.getLatestVersion())
                .publishedVersion(source.getPublishedVersion())
                .version(version)
                .draftGraph(source.getDraftGraph())
                .draftFormSchema(source.getDraftFormSchema() != null ? source.getDraftFormSchema() : new LinkedHashMap<>())
                .draftFieldPermissions(source.getDraftFieldPermissions() != null
                        ? source.getDraftFieldPermissions() : new LinkedHashMap<>())
                .draftPolicy(source.getDraftPolicy())
                .spelEnabled(isSpelEnabled())
                .createTime(source.getCreateTime())
                .updateTime(source.getUpdateTime())
                .build();
    }

    /**
     * 将不可变流程发布版本快照转换为上层 VO。
     *
     * @param source 底座版本快照视图
     * @return {@link WorkflowDefinitionVersionVO}
     */
    public WorkflowDefinitionVersionVO toDefinitionVersionVO(ProcessDefinitionVersionVO source) {
        if (source == null) {
            return null;
        }
        return WorkflowDefinitionVersionVO.builder()
                .id(source.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(source.getTenantId()))
                .processDefId(source.getProcessDefId())
                .processKey(source.getProcessKey())
                .versionNo(source.getVersionNo())
                .name(source.getName())
                .category(source.getCategory())
                .categoryLabel(resolveCategoryLabel(source.getCategory()))
                .graph(source.getGraph())
                .formSchema(source.getFormSchema() != null ? source.getFormSchema() : new LinkedHashMap<>())
                .fieldPermissions(source.getFieldPermissions() != null
                        ? source.getFieldPermissions() : new LinkedHashMap<>())
                .policy(source.getPolicy())
                .spelEnabled(isSpelEnabled())
                .createTime(source.getCreateTime())
                .build();
    }

    /**
     * 将流程实例实体与合规裁切后的表单数据组装为上层 {@link WorkflowInstanceVO}。
     *
     * @param instance       流程实例实体
     * @param processName    流程名称（可空）
     * @param visibleFormData 当前视角剥离 {@code HIDDEN} 后的表单数据
     * @param activeUserMap  批量活跃用户映射
     * @return {@link WorkflowInstanceVO}
     */
    public WorkflowInstanceVO toInstanceVO(
            ProcessInstance instance,
            String processName,
            Map<String, Object> visibleFormData,
            Map<Long, RecipientUserDTO> activeUserMap
    ) {
        if (instance == null) {
            return null;
        }
        String[] bizParts = WorkflowContextSupport.splitBusinessKey(instance.getBusinessKey());
        return WorkflowInstanceVO.builder()
                .id(instance.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(instance.getTenantId()))
                .processDefId(instance.getProcessDefId())
                .processKey(instance.getProcessKey())
                .processName(processName)
                .versionNo(instance.getVersionNo())
                .businessKey(instance.getBusinessKey())
                .bizType(bizParts[0])
                .bizKey(bizParts[1])
                .title(instance.getTitle())
                .starterId(instance.getStarterId())
                .starterName(resolveUserDisplayName(instance.getStarterId(), activeUserMap))
                .status(instance.getStatus())
                .statusLabel(resolveInstanceStatusLabel(instance.getStatus()))
                .formData(visibleFormData != null ? visibleFormData : new LinkedHashMap<>())
                .variables(instance.getVariables() != null ? new LinkedHashMap<>(instance.getVariables()) : new LinkedHashMap<>())
                .startTime(instance.getStartTime())
                .endTime(instance.getEndTime())
                .build();
    }

    /**
     * 将底座 {@link ProcessInstanceVO} 转换为上层 {@link WorkflowInstanceVO}。
     *
     * @param vo            底座实例视图
     * @param processName   流程名称
     * @param visibleForm   可见表单（为空时默认回退原始 {@code vo.getFormData()}）
     * @param activeUserMap 活跃用户映射
     * @return {@link WorkflowInstanceVO}
     */
    public WorkflowInstanceVO toInstanceVO(
            ProcessInstanceVO vo,
            String processName,
            Map<String, Object> visibleForm,
            Map<Long, RecipientUserDTO> activeUserMap
    ) {
        if (vo == null) {
            return null;
        }
        String[] bizParts = WorkflowContextSupport.splitBusinessKey(vo.getBusinessKey());
        Map<String, Object> resolvedForm = visibleForm != null
                ? visibleForm
                : (vo.getFormData() != null ? new LinkedHashMap<>(vo.getFormData()) : new LinkedHashMap<>());
        return WorkflowInstanceVO.builder()
                .id(vo.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(vo.getTenantId()))
                .processDefId(vo.getProcessDefId())
                .processKey(vo.getProcessKey())
                .processName(processName)
                .versionNo(vo.getVersionNo())
                .businessKey(vo.getBusinessKey())
                .bizType(bizParts[0])
                .bizKey(bizParts[1])
                .title(vo.getTitle())
                .starterId(vo.getStarterId())
                .starterName(resolveUserDisplayName(vo.getStarterId(), activeUserMap))
                .status(vo.getStatus())
                .statusLabel(resolveInstanceStatusLabel(vo.getStatus()))
                .formData(resolvedForm)
                .variables(vo.getVariables() != null ? new LinkedHashMap<>(vo.getVariables()) : new LinkedHashMap<>())
                .startTime(vo.getStartTime())
                .endTime(vo.getEndTime())
                .build();
    }

    /**
     * 将任务实体转换为上层 {@link io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO}，并可选标注待办受派人是否已停用。
     *
     * @param task                  任务实体
     * @param instance              所属流程实例（可空）
     * @param activeUserMap         批量活跃用户映射
     * @param detectInactiveAssignee 是否为未决待办检查受派人失效标记
     * @return {@link io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO}
     */
    public io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO toTaskVO(
            WorkflowTask task,
            ProcessInstanceVO instance,
            Map<Long, RecipientUserDTO> activeUserMap,
            boolean detectInactiveAssignee
    ) {
        return toTaskVO(task, instance, activeUserMap, detectInactiveAssignee, false);
    }

    /**
     * 将任务实体转换为上层 {@link io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO}，并标注受派人失效与可快批预判标记。
     *
     * @param task                   任务实体
     * @param instance               所属流程实例（可空）
     * @param activeUserMap          批量活跃用户映射
     * @param detectInactiveAssignee 是否为未决待办检查受派人失效标记
     * @param quickApproveAllowed    是否允许无表单快捷批量同意
     * @return {@link io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO}
     */
    public io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO toTaskVO(
            WorkflowTask task,
            ProcessInstanceVO instance,
            Map<Long, RecipientUserDTO> activeUserMap,
            boolean detectInactiveAssignee,
            boolean quickApproveAllowed
    ) {
        if (task == null) {
            return null;
        }
        boolean inactive = detectInactiveAssignee
                && task.getStatus() == WorkflowTaskStatus.PENDING
                && isUserInactive(task.getAssigneeId(), activeUserMap);
        return io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO.builder()
                .id(task.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(task.getTenantId()))
                .instanceId(task.getInstanceId())
                .tokenId(task.getTokenId())
                .processKey(instance != null ? instance.getProcessKey() : null)
                .title(instance != null ? instance.getTitle() : null)
                .starterId(instance != null ? instance.getStarterId() : null)
                .starterName(instance != null ? resolveUserDisplayName(instance.getStarterId(), activeUserMap) : null)
                .nodeId(task.getNodeId())
                .nodeName(task.getNodeName())
                .assigneeId(task.getAssigneeId())
                .assigneeName(resolveUserDisplayName(task.getAssigneeId(), activeUserMap))
                .assigneeInactive(inactive)
                .quickApproveAllowed(quickApproveAllowed && task.getStatus() == WorkflowTaskStatus.PENDING)
                .signType(task.getSignType())
                .status(task.getStatus())
                .statusLabel(resolveTaskStatusLabel(task.getStatus()))
                .comment(task.getComment())
                .dueTime(task.getDueTime())
                .finishTime(task.getFinishTime())
                .createTime(task.getCreateTime())
                .build();
    }

    /**
     * 将底座 {@link WorkflowTaskVO} 列表行视图转换为上层 {@link io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO}。
     *
     * @param vo                     底座任务视图
     * @param instance               关联实例概要（可空）
     * @param activeUserMap          批量活跃用户映射
     * @param detectInactiveAssignee 是否检测未决任务受派人失效状态
     * @return 上层任务视图
     */
    public io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO toTaskVO(
            WorkflowTaskVO vo,
            ProcessInstanceVO instance,
            Map<Long, RecipientUserDTO> activeUserMap,
            boolean detectInactiveAssignee
    ) {
        return toTaskVO(vo, instance, activeUserMap, detectInactiveAssignee, false);
    }

    /**
     * 将底座 {@link WorkflowTaskVO} 列表行视图转换为上层 {@link io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO}（携带可快批预判标记）。
     *
     * @param vo                     底座任务视图
     * @param instance               关联实例概要（可空）
     * @param activeUserMap          批量活跃用户映射
     * @param detectInactiveAssignee 是否检测未决任务受派人失效状态
     * @param quickApproveAllowed    是否允许无表单快捷批量同意
     * @return 上层任务视图
     */
    public io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO toTaskVO(
            WorkflowTaskVO vo,
            ProcessInstanceVO instance,
            Map<Long, RecipientUserDTO> activeUserMap,
            boolean detectInactiveAssignee,
            boolean quickApproveAllowed
    ) {
        if (vo == null) {
            return null;
        }
        boolean inactive = detectInactiveAssignee
                && vo.getStatus() == WorkflowTaskStatus.PENDING
                && isUserInactive(vo.getAssigneeId(), activeUserMap);
        return io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO.builder()
                .id(vo.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(vo.getTenantId()))
                .instanceId(vo.getInstanceId())
                .tokenId(vo.getTokenId())
                .processKey(instance != null ? instance.getProcessKey() : null)
                .title(instance != null ? instance.getTitle() : null)
                .starterId(instance != null ? instance.getStarterId() : null)
                .starterName(instance != null ? resolveUserDisplayName(instance.getStarterId(), activeUserMap) : null)
                .nodeId(vo.getNodeId())
                .nodeName(vo.getNodeName())
                .assigneeId(vo.getAssigneeId())
                .assigneeName(resolveUserDisplayName(vo.getAssigneeId(), activeUserMap))
                .assigneeInactive(inactive)
                .quickApproveAllowed(quickApproveAllowed && vo.getStatus() == WorkflowTaskStatus.PENDING)
                .signType(vo.getSignType())
                .status(vo.getStatus())
                .statusLabel(resolveTaskStatusLabel(vo.getStatus()))
                .comment(vo.getComment())
                .dueTime(vo.getDueTime())
                .finishTime(vo.getFinishTime())
                .createTime(vo.getCreateTime())
                .build();
    }

    /**
     * 将审批流转流水转换为上层 {@link WorkflowTaskHistoryVO}，缺失人员自动回落 {@code #<userId>}。
     *
     * @param history       流水记录
     * @param activeUserMap 活跃用户映射
     * @return {@link WorkflowTaskHistoryVO}
     */
    public WorkflowTaskHistoryVO toHistoryVO(TaskHistoryVO history, Map<Long, RecipientUserDTO> activeUserMap) {
        if (history == null) {
            return null;
        }
        return WorkflowTaskHistoryVO.builder()
                .id(history.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(history.getTenantId()))
                .instanceId(history.getInstanceId())
                .taskId(history.getTaskId())
                .nodeId(history.getNodeId())
                .nodeName(history.getNodeName())
                .actionType(history.getActionType())
                .actionLabel(history.getActionType() != null ? history.getActionType().getLabel() : null)
                .operatorId(history.getOperatorId())
                .operatorName(resolveUserDisplayName(history.getOperatorId(), activeUserMap))
                .targetUserId(history.getTargetUserId())
                .targetUserName(resolveUserDisplayName(history.getTargetUserId(), activeUserMap))
                .targetNodeId(history.getTargetNodeId())
                .comment(history.getComment())
                .operateTime(history.getOperateTime())
                .build();
    }

    /**
     * 将抄送记录转换为上层 {@link WorkflowCcRecordVO}。
     *
     * @param cc            抄送记录
     * @param instance      关联实例（可空）
     * @param activeUserMap 活跃用户映射
     * @return {@link WorkflowCcRecordVO}
     */
    public WorkflowCcRecordVO toCcRecordVO(
            CcRecordVO cc,
            ProcessInstanceVO instance,
            Map<Long, RecipientUserDTO> activeUserMap
    ) {
        if (cc == null) {
            return null;
        }
        return WorkflowCcRecordVO.builder()
                .id(cc.getId())
                .tenantId(WorkflowContextSupport.parseNonNegativeLong(cc.getTenantId()))
                .instanceId(cc.getInstanceId())
                .processKey(instance != null ? instance.getProcessKey() : null)
                .title(instance != null ? instance.getTitle() : null)
                .taskId(cc.getTaskId())
                .nodeId(cc.getNodeId())
                .nodeName(cc.getNodeName())
                .receiverId(cc.getReceiverId())
                .receiverName(resolveUserDisplayName(cc.getReceiverId(), activeUserMap))
                .senderId(cc.getSenderId())
                .senderName(resolveUserDisplayName(cc.getSenderId(), activeUserMap))
                .comment(cc.getComment())
                .readStatus(cc.getReadStatus())
                .readTime(cc.getReadTime())
                .createTime(cc.getCreateTime())
                .build();
    }

    /**
     * 抽取流程图中配置为 {@code STARTER_SELECT} 的审批节点候选约束列表，供发起和退回重提表单提示选人。
     *
     * @param graph 流程图模型
     * @return 自选审批人节点清单
     */
    public List<WorkflowAvailableDefinitionVO.StarterSelectableNodeVO> extractStarterSelectableNodes(ProcessGraph graph) {
        if (graph == null || CollectionUtils.isEmpty(graph.getNodes())) {
            return Collections.emptyList();
        }
        List<WorkflowAvailableDefinitionVO.StarterSelectableNodeVO> result = new ArrayList<>();
        for (WorkflowNode node : graph.getNodes()) {
            if (node == null || node.getNodeType() != WorkflowNodeType.USER_TASK) {
                continue;
            }
            AssigneeConfig config = node.getAssigneeConfig();
            if (config == null || config.getType() != AssigneeType.STARTER_SELECT) {
                continue;
            }
            String candidateType = null;
            if (config.getParams() != null && config.getParams().get("candidateType") != null) {
                candidateType = String.valueOf(config.getParams().get("candidateType")).trim();
            }
            List<String> candidateIds = config.getValues() != null
                    ? config.getValues().stream().filter(StringUtils::hasText).map(String::trim).toList()
                    : Collections.emptyList();
            if (candidateType == null && !candidateIds.isEmpty()) {
                candidateType = "USER";
            }
            boolean multiple = node.getSignType() != null && node.getSignType() != io.github.atengk.boot.workflow.enums.SignType.SINGLE;
            result.add(WorkflowAvailableDefinitionVO.StarterSelectableNodeVO.builder()
                    .nodeId(node.getNodeId())
                    .nodeName(node.getNodeName())
                    .candidateType(candidateType)
                    .candidateIds(candidateIds)
                    .multiple(multiple)
                    .build());
        }
        return result;
    }

    /**
     * 基于流程图、令牌、待办与历史流水精准推算五态节点运行高亮状态字典
     * （{@code COMPLETED / CURRENT / REJECTED / RETURNED / PENDING}）。
     *
     * @param instance  流程实例实体
     * @param graph     版本流程图
     * @param tokens    执行令牌列表
     * @param tasks     任务列表
     * @param histories 流转历史列表
     * @return 节点 ID 到五态字符串的有序映射
     */
    public Map<String, String> buildNodeStatusMap(
            ProcessInstance instance,
            ProcessGraph graph,
            List<ExecutionToken> tokens,
            List<WorkflowTask> tasks,
            List<TaskHistory> histories
    ) {
        if (graph == null || CollectionUtils.isEmpty(graph.getNodes())) {
            return new LinkedHashMap<>();
        }
        Map<String, String> statusMap = new LinkedHashMap<>();
        List<String> endNodeIds = new ArrayList<>();
        String startNodeId = null;
        for (WorkflowNode node : graph.getNodes()) {
            if (node == null || !StringUtils.hasText(node.getNodeId())) {
                continue;
            }
            statusMap.put(node.getNodeId(), "PENDING");
            if (node.getNodeType() == WorkflowNodeType.START) {
                startNodeId = node.getNodeId();
            } else if (node.getNodeType() == WorkflowNodeType.END) {
                endNodeIds.add(node.getNodeId());
            }
        }
        if (startNodeId != null) {
            statusMap.put(startNodeId, "COMPLETED");
        }

        if (!CollectionUtils.isEmpty(histories)) {
            for (TaskHistory h : histories) {
                if (h == null || !StringUtils.hasText(h.getNodeId())) {
                    continue;
                }
                WorkflowActionType action = h.getActionType();
                if (action == null) {
                    continue;
                }
                switch (action) {
                    case REJECT, AUTO_REJECT, ADMIN_TERMINATE -> statusMap.put(h.getNodeId(), "REJECTED");
                    case RETURN -> statusMap.put(h.getNodeId(), "RETURNED");
                    case START, RESUBMIT, APPROVE, TRANSFER, CC, ADMIN_REASSIGN, AUTO_PASS, SERVICE_EXEC ->
                            statusMap.put(h.getNodeId(), "COMPLETED");
                    default -> {
                    }
                }
            }
        }

        ProcessInstanceStatus instanceStatus = instance != null ? instance.getStatus() : null;
        if (instanceStatus == ProcessInstanceStatus.RUNNING) {
            Set<String> activeNodes = new HashSet<>();
            if (!CollectionUtils.isEmpty(tokens)) {
                for (ExecutionToken token : tokens) {
                    if (token != null
                            && token.getStatus() != null
                            && (token.getStatus() == io.github.atengk.boot.workflow.enums.ExecutionTokenStatus.ACTIVE
                                || token.getStatus() == io.github.atengk.boot.workflow.enums.ExecutionTokenStatus.WAITING_JOIN)
                            && StringUtils.hasText(token.getCurrentNodeId())) {
                        activeNodes.add(token.getCurrentNodeId());
                    }
                }
            }
            if (!CollectionUtils.isEmpty(tasks)) {
                for (WorkflowTask task : tasks) {
                    if (task != null && task.getStatus() == WorkflowTaskStatus.PENDING && StringUtils.hasText(task.getNodeId())) {
                        activeNodes.add(task.getNodeId());
                    }
                }
            }
            for (String activeNode : activeNodes) {
                if (statusMap.containsKey(activeNode)) {
                    statusMap.put(activeNode, "CURRENT");
                }
            }
        } else if (instanceStatus == ProcessInstanceStatus.RETURNED && startNodeId != null) {
            statusMap.put(startNodeId, "RETURNED");
        } else if (instanceStatus == ProcessInstanceStatus.APPROVED) {
            for (String endId : endNodeIds) {
                statusMap.put(endId, "COMPLETED");
            }
        } else if (instanceStatus == ProcessInstanceStatus.REJECTED) {
            for (WorkflowNode node : graph.getNodes()) {
                if (node != null && node.getNodeType() == WorkflowNodeType.END && StringUtils.hasText(node.getNodeId())) {
                    if (node.getEndStatus() == ProcessInstanceStatus.REJECTED || endNodeIds.size() == 1) {
                        statusMap.put(node.getNodeId(), "REJECTED");
                    }
                }
            }
        }
        return statusMap;
    }

    /**
     * 解析分类枚举展示文本。
     *
     * @param category 分类编码
     * @return 展示标签，未识别返回原值
     */
    public static String resolveCategoryLabel(String category) {
        WorkflowCategoryEnum parsed = WorkflowCategoryEnum.fromCode(category);
        return parsed != null ? parsed.getLabel() : category;
    }

    private static String resolveDefinitionStatusLabel(ProcessDefinitionStatus status) {
        return status != null ? status.getLabel() : null;
    }

    private static String resolveInstanceStatusLabel(ProcessInstanceStatus status) {
        return status != null ? status.getLabel() : null;
    }

    private static String resolveTaskStatusLabel(WorkflowTaskStatus status) {
        return status != null ? status.getLabel() : null;
    }
}
