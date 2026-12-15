package io.github.atengk.solid.ext.workflow.service;

import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.workflow.exception.WorkflowException;
import io.github.atengk.boot.workflow.exception.WorkflowResultCode;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinition;
import io.github.atengk.boot.workflow.model.request.ProcessDefinitionQuery;
import io.github.atengk.boot.workflow.model.request.SaveProcessDefinitionRequest;
import io.github.atengk.boot.workflow.model.vo.ProcessDefinitionVO;
import io.github.atengk.boot.workflow.model.vo.ProcessDefinitionVersionVO;
import io.github.atengk.boot.workflow.spi.WorkflowServiceTaskHandler;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionRepository;
import io.github.atengk.boot.workflow.template.WorkflowTemplate;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.api.spi.SolidWorkflowServiceTaskHandler;
import io.github.atengk.solid.ext.workflow.preset.WorkflowPresetDefinition;
import io.github.atengk.solid.ext.workflow.preset.WorkflowPresetLibrary;
import io.github.atengk.solid.ext.workflow.request.WorkflowDefinitionPageQuery;
import io.github.atengk.solid.ext.workflow.request.WorkflowSaveDraftRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowValidateDefinitionRequest;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.validator.WorkflowDefinitionValidationResult;
import io.github.atengk.solid.ext.workflow.validator.WorkflowDefinitionValidator;
import io.github.atengk.solid.ext.workflow.vo.WorkflowDefinitionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowDefinitionVersionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowPresetVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowRecipientOptionsVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowServiceHandlerVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowValidationIssueVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowValidationVO;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 流程定义治理、白名单发现、只读预设模板、发布强校验及统一选人非敏感选项服务。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class WorkflowDefinitionManageService {

    private static final int DEFAULT_USER_OPTION_LIMIT = 50;
    private static final int MAX_USER_OPTION_LIMIT = 200;

    private final WorkflowTemplate workflowTemplate;
    private final ProcessDefinitionRepository definitionRepository;
    private final WorkflowDefinitionValidator definitionValidator;
    private final WorkflowPresetLibrary presetLibrary;
    private final ObjectProvider<WorkflowServiceTaskHandler> serviceTaskHandlersProvider;
    private final ObjectProvider<RemoteRecipientService> recipientServiceProvider;
    private final WorkflowViewAssembler viewAssembler;

    /**
     * 发现当前服务端已注册的全部 {@code SERVICE_TASK} 处理器白名单元数据。
     *
     * @return 处理器元数据列表
     */
    public List<WorkflowServiceHandlerVO> listServiceHandlers() {
        Map<String, WorkflowServiceHandlerVO> dedup = new LinkedHashMap<>();
        serviceTaskHandlersProvider.orderedStream().forEach(handler -> {
            if (handler == null || !StringUtils.hasText(handler.getHandlerKey())) {
                return;
            }
            String key = handler.getHandlerKey().trim();
            String displayName = handler instanceof SolidWorkflowServiceTaskHandler solidHandler
                    ? solidHandler.getDisplayName()
                    : key;
            String description = handler instanceof SolidWorkflowServiceTaskHandler solidHandler
                    ? solidHandler.getDescription()
                    : "";
            dedup.putIfAbsent(key, WorkflowServiceHandlerVO.builder()
                    .handlerKey(key)
                    .displayName(StringUtils.hasText(displayName) ? displayName : key)
                    .description(description != null ? description : "")
                    .build());
        });
        return List.copyOf(dedup.values());
    }

    /**
     * 返回内置只读示范预设流程模板列表。
     *
     * @return 预设模板列表
     */
    public List<WorkflowPresetVO> listPresets() {
        List<WorkflowPresetDefinition> presets = presetLibrary.listPresets();
        if (CollectionUtils.isEmpty(presets)) {
            return Collections.emptyList();
        }
        return presets.stream()
                .map(p -> WorkflowPresetVO.builder()
                        .presetKey(p.presetKey())
                        .suggestedKey(p.suggestedKey())
                        .name(p.name())
                        .category(p.category())
                        .categoryLabel(WorkflowViewAssembler.resolveCategoryLabel(p.category()))
                        .description(p.description())
                        .graph(p.graph())
                        .formSchema(p.formSchema() != null ? p.formSchema() : new LinkedHashMap<>())
                        .fieldPermissions(p.fieldPermissions() != null ? p.fieldPermissions() : new LinkedHashMap<>())
                        .policy(p.policy())
                        .build())
                .toList();
    }

    /**
     * 分页查询当前工作租户流程定义列表。
     *
     * @param operator 操作人与租户上下文
     * @param query    分页筛选条件
     * @return 流程定义分页结果
     */
    public PageResult<WorkflowDefinitionVO> pageDefinitions(
            WorkflowOperatorContext operator,
            WorkflowDefinitionPageQuery query
    ) {
        WorkflowDefinitionPageQuery effective = query != null ? query : new WorkflowDefinitionPageQuery();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessDefinitionQuery engineQuery = new ProcessDefinitionQuery();
                engineQuery.setCurrent(effective.safeCurrent());
                engineQuery.setSize(effective.safeSize());
                engineQuery.setSorts(effective.getSorts());
                engineQuery.setProcessKey(WorkflowContextSupport.trimToNull(effective.getProcessKey()));
                engineQuery.setNameKeyword(WorkflowContextSupport.trimToNull(effective.getNameKeyword()));
                engineQuery.setCategory(WorkflowContextSupport.trimToNull(effective.getCategory()));
                engineQuery.setStatus(effective.getStatus());

                PageResult<ProcessDefinitionVO> page = workflowTemplate.pageDefinitions(engineQuery);
                return page.map(item -> viewAssembler.toDefinitionVO(item, null));
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 根据编码获取流程定义详情与最新乐观锁版本号。
     *
     * @param operator   操作人与租户上下文
     * @param processKey 流程唯一编码
     * @return 流程定义视图对象
     */
    public WorkflowDefinitionVO getDefinition(WorkflowOperatorContext operator, String processKey) {
        String key = WorkflowContextSupport.trimToNull(processKey);
        if (key == null) {
            throw new WorkflowException(WorkflowResultCode.INVALID_PARAMETER, "processKey 不能为空");
        }
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessDefinitionVO vo = workflowTemplate.getDefinitionByKey(key);
                if (vo == null) {
                    throw new WorkflowException(WorkflowResultCode.PROCESS_DEF_NOT_FOUND, "流程定义不存在: " + key);
                }
                ProcessDefinition entity = definitionRepository.findByProcessKey(operator.effectiveTenantIdStr(), key);
                Integer version = entity != null ? entity.getVersion() : null;
                return viewAssembler.toDefinitionVO(vo, version);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 查询流程定义全部不可变已发布历史版本列表。
     *
     * @param operator   操作人与租户上下文
     * @param processKey 流程编码
     * @return 不可变版本快照列表
     */
    public List<WorkflowDefinitionVersionVO> listVersions(WorkflowOperatorContext operator, String processKey) {
        String key = WorkflowContextSupport.trimToNull(processKey);
        if (key == null) {
            throw new WorkflowException(WorkflowResultCode.INVALID_PARAMETER, "processKey 不能为空");
        }
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                List<ProcessDefinitionVersionVO> list = workflowTemplate.listDefinitionVersions(key);
                if (CollectionUtils.isEmpty(list)) {
                    return Collections.emptyList();
                }
                return list.stream().map(viewAssembler::toDefinitionVersionVO).toList();
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 查询指定不可变发布版本详情快照（含当前 {@code spelEnabled} 全局能力标识）。
     *
     * @param operator   操作人与租户上下文
     * @param processKey 流程编码
     * @param versionNo  发布版本号
     * @return 版本快照视图对象
     */
    public WorkflowDefinitionVersionVO getVersion(
            WorkflowOperatorContext operator,
            String processKey,
            Integer versionNo
    ) {
        String key = WorkflowContextSupport.trimToNull(processKey);
        if (key == null || versionNo == null) {
            throw new WorkflowException(WorkflowResultCode.INVALID_PARAMETER, "processKey 与 versionNo 不能为空");
        }
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessDefinitionVersionVO vo = workflowTemplate.getDefinitionVersion(key, versionNo);
                if (vo == null) {
                    throw new WorkflowException(
                            WorkflowResultCode.PROCESS_DEF_VERSION_NOT_FOUND, "流程定义版本不存在: " + key + "@" + versionNo);
                }
                return viewAssembler.toDefinitionVersionVO(vo);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 干跑全量校验流程图结构、14+3 表单白名单、权限矩阵、字节上限、服务处理器白名单与 SpEL 守卫。
     *
     * @param operator 操作人与租户上下文
     * @param request  待校验定义负载
     * @return 诊断报告视图对象
     */
    public WorkflowValidationVO validateDefinition(
            WorkflowOperatorContext operator,
            WorkflowValidateDefinitionRequest request
    ) {
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            WorkflowDefinitionValidationResult result = definitionValidator.validate(
                    request.getGraph(),
                    request.getFormSchema(),
                    request.getFieldPermissions(),
                    request.getPolicy()
            );
            List<WorkflowValidationIssueVO> issues = result.issues().stream()
                    .map(issue -> WorkflowValidationIssueVO.builder()
                            .code(issue.resultCode().getCode())
                            .errorKey(issue.resultCode().name())
                            .path(issue.path())
                            .message(issue.message())
                            .build())
                    .toList();
            return WorkflowValidationVO.builder()
                    .valid(result.valid())
                    .issues(issues)
                    .build();
        });
    }

    /**
     * 保存或更新流程定义草稿（若客户端携带乐观锁 {@code version} 则严格校验防并发覆盖冲突）。
     *
     * @param operator 操作人与租户上下文
     * @param request  草稿保存参数
     * @return 更新后的流程定义视图对象
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowDefinitionVO saveDraft(WorkflowOperatorContext operator, WorkflowSaveDraftRequest request) {
        String key = request.getProcessKey().trim();
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                if (request.getVersion() != null) {
                    ProcessDefinition existing = definitionRepository.findByProcessKey(
                            operator.effectiveTenantIdStr(), key);
                    if (existing != null && !Objects.equals(existing.getVersion(), request.getVersion())) {
                        throw new WorkflowException(WorkflowResultCode.CONCURRENT_MODIFICATION,
                                "流程定义草稿已被其他管理员修改，请刷新后重试: " + key);
                    }
                }
                SaveProcessDefinitionRequest saveReq = SaveProcessDefinitionRequest.builder()
                        .processKey(key)
                        .name(request.getName().trim())
                        .category(WorkflowContextSupport.trimToNull(request.getCategory()))
                        .graph(request.getGraph())
                        .formSchema(request.getFormSchema() != null ? request.getFormSchema() : new LinkedHashMap<>())
                        .fieldPermissions(request.getFieldPermissions() != null
                                ? request.getFieldPermissions() : new LinkedHashMap<>())
                        .policy(request.getPolicy())
                        .build();
                ProcessDefinitionVO saved = workflowTemplate.saveDraft(saveReq);
                ProcessDefinition latest = definitionRepository.findByProcessKey(
                        operator.effectiveTenantIdStr(), key);
                Integer version = latest != null ? latest.getVersion() : null;
                return viewAssembler.toDefinitionVO(saved, version);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 先执行上层图/表单/白名单/SpEL 强校验再委托发布不可变版本快照。
     *
     * @param operator   操作人与租户上下文
     * @param processKey 流程编码
     * @return 新发布的不可变版本快照视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowDefinitionVersionVO publishDefinition(WorkflowOperatorContext operator, String processKey) {
        String key = WorkflowContextSupport.trimToNull(processKey);
        if (key == null) {
            throw new WorkflowException(WorkflowResultCode.INVALID_PARAMETER, "processKey 不能为空");
        }
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessDefinition existing = definitionRepository.findByProcessKey(
                        operator.effectiveTenantIdStr(), key);
                if (existing == null) {
                    throw new WorkflowException(WorkflowResultCode.PROCESS_DEF_NOT_FOUND, "流程定义不存在: " + key);
                }
                definitionValidator.assertValid(
                        existing.getDraftGraph(),
                        existing.getDraftFormSchema(),
                        existing.getDraftFieldPermissions(),
                        existing.getDraftPolicy()
                );
                ProcessDefinitionVersionVO published = workflowTemplate.publishDefinition(key);
                return viewAssembler.toDefinitionVersionVO(published);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 挂起已发布的流程定义。
     *
     * @param operator   操作人与租户上下文
     * @param processKey 流程编码
     * @return 更新后的流程定义视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowDefinitionVO suspendDefinition(WorkflowOperatorContext operator, String processKey) {
        String key = WorkflowContextSupport.trimToNull(processKey);
        if (key == null) {
            throw new WorkflowException(WorkflowResultCode.INVALID_PARAMETER, "processKey 不能为空");
        }
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessDefinitionVO suspended = workflowTemplate.suspendDefinition(key);
                ProcessDefinition latest = definitionRepository.findByProcessKey(
                        operator.effectiveTenantIdStr(), key);
                return viewAssembler.toDefinitionVO(suspended, latest != null ? latest.getVersion() : null);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 恢复已挂起的流程定义。
     *
     * @param operator   操作人与租户上下文
     * @param processKey 流程编码
     * @return 更新后的流程定义视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowDefinitionVO resumeDefinition(WorkflowOperatorContext operator, String processKey) {
        String key = WorkflowContextSupport.trimToNull(processKey);
        if (key == null) {
            throw new WorkflowException(WorkflowResultCode.INVALID_PARAMETER, "processKey 不能为空");
        }
        return WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                ProcessDefinitionVO resumed = workflowTemplate.resumeDefinition(key);
                ProcessDefinition latest = definitionRepository.findByProcessKey(
                        operator.effectiveTenantIdStr(), key);
                return viewAssembler.toDefinitionVO(resumed, latest != null ? latest.getVersion() : null);
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 软删除指定流程定义（若仍存在运行中或退回待重提实例则由引擎抛出 {@code 65009} 拦截）。
     *
     * @param operator   操作人与租户上下文
     * @param processKey 流程编码
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDefinition(WorkflowOperatorContext operator, String processKey) {
        String key = WorkflowContextSupport.trimToNull(processKey);
        if (key == null) {
            throw new WorkflowException(WorkflowResultCode.INVALID_PARAMETER, "processKey 不能为空");
        }
        WorkflowExecutionContextHolder.runWith(operator.effectiveTenantId(), operator.userId(), () -> {
            try {
                workflowTemplate.deleteDefinition(key);
                return null;
            } catch (RuntimeException ex) {
                throw WorkflowContextSupport.unwrapExtBusinessException(ex);
            }
        });
    }

    /**
     * 聚合返回当前工作租户非敏感选人选项（启用的部门树含负责人主键、角色及受控关键字人员列表）。
     *
     * @param operator 操作人与租户上下文
     * @param keyword  人员关键字（可空）
     * @param limit    人员最大返回条数（1 ~ 200，默认 50）
     * @return 统一选人非敏感选项视图
     */
    public WorkflowRecipientOptionsVO getRecipientOptions(
            WorkflowOperatorContext operator,
            String keyword,
            Integer limit
    ) {
        RemoteRecipientService recipientService = recipientServiceProvider.getIfAvailable();
        if (recipientService == null) {
            return WorkflowRecipientOptionsVO.builder().build();
        }
        Long tenantId = operator.effectiveTenantId();
        int safeLimit = limit == null
                ? DEFAULT_USER_OPTION_LIMIT
                : Math.min(Math.max(limit, 1), MAX_USER_OPTION_LIMIT);

        List<RecipientDeptOptionDTO> rawDepts = recipientService.listActiveDeptOptions(tenantId);
        List<RecipientRoleOptionDTO> rawRoles = recipientService.listActiveRoleOptions(tenantId);
        List<RecipientUserDTO> rawUsers = recipientService.listActiveUserOptions(
                tenantId, WorkflowContextSupport.trimToNull(keyword), safeLimit);

        return WorkflowRecipientOptionsVO.builder()
                .departments(mapDeptOptions(rawDepts))
                .roles(mapRoleOptions(rawRoles))
                .users(mapUserOptions(rawUsers))
                .build();
    }

    private static List<WorkflowRecipientOptionsVO.DeptOptionVO> mapDeptOptions(List<RecipientDeptOptionDTO> source) {
        if (CollectionUtils.isEmpty(source)) {
            return Collections.emptyList();
        }
        return source.stream()
                .filter(Objects::nonNull)
                .map(d -> WorkflowRecipientOptionsVO.DeptOptionVO.builder()
                        .id(d.getId())
                        .parentId(d.getParentId())
                        .deptName(d.getDeptName())
                        .sort(d.getSort())
                        .leaderUserId(d.getLeaderUserId())
                        .children(mapDeptOptions(d.getChildren()))
                        .build())
                .toList();
    }

    private static List<WorkflowRecipientOptionsVO.RoleOptionVO> mapRoleOptions(List<RecipientRoleOptionDTO> source) {
        if (CollectionUtils.isEmpty(source)) {
            return Collections.emptyList();
        }
        return source.stream()
                .filter(Objects::nonNull)
                .map(r -> WorkflowRecipientOptionsVO.RoleOptionVO.builder()
                        .id(r.getId())
                        .roleName(r.getRoleName())
                        .roleKey(r.getRoleKey())
                        .sort(r.getSort())
                        .build())
                .toList();
    }

    private static List<WorkflowRecipientOptionsVO.UserOptionVO> mapUserOptions(List<RecipientUserDTO> source) {
        if (CollectionUtils.isEmpty(source)) {
            return Collections.emptyList();
        }
        return source.stream()
                .filter(Objects::nonNull)
                .map(u -> WorkflowRecipientOptionsVO.UserOptionVO.builder()
                        .userId(u.getUserId())
                        .username(u.getUsername())
                        .nickname(u.getNickname())
                        .deptId(u.getDeptId())
                        .deptName(u.getDeptName())
                        .build())
                .toList();
    }
}
