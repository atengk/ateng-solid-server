package io.github.atengk.solid.ext.workflow.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.workflow.enums.ExecutionTokenStatus;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.enums.WorkflowTaskStatus;
import io.github.atengk.boot.workflow.exception.WorkflowException;
import io.github.atengk.boot.workflow.exception.WorkflowResultCode;
import io.github.atengk.boot.workflow.model.domain.ExecutionToken;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinition;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.TaskHistory;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.properties.WorkflowProperties;
import io.github.atengk.boot.workflow.spi.WorkflowServiceTaskHandler;
import io.github.atengk.boot.workflow.spi.repository.ExecutionTokenRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.boot.workflow.spi.repository.TaskHistoryRepository;
import io.github.atengk.boot.workflow.spi.repository.WorkflowTaskRepository;
import io.github.atengk.boot.workflow.template.WorkflowTemplate;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentService;
import io.github.atengk.solid.ext.workflow.preset.WorkflowPresetLibrary;
import io.github.atengk.solid.ext.workflow.request.WorkflowAdminReassignRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowAdminTerminateRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstanceStartRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowSaveDraftRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowValidateDefinitionRequest;
import io.github.atengk.solid.ext.workflow.resolver.SolidWorkflowAssigneeResolver;
import io.github.atengk.solid.ext.workflow.security.WorkflowFormReadMasker;
import io.github.atengk.solid.ext.workflow.security.WorkflowInstanceAccessGuard;
import io.github.atengk.solid.ext.workflow.support.WorkflowNodePolicySupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.validator.WorkflowDefinitionValidationIssue;
import io.github.atengk.solid.ext.workflow.validator.WorkflowDefinitionValidationResult;
import io.github.atengk.solid.ext.workflow.validator.WorkflowDefinitionValidator;
import io.github.atengk.solid.ext.workflow.vo.WorkflowAttachmentVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowDefinitionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowValidationVO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作流上层纯净 VO 字符串雪花主键序列化、五态图高亮/离职标注及定义/运行/监控服务核心护栏单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class WorkflowWebServicesAndMaskingTest {

    @Test
    @DisplayName("上层 VO 在默认 ObjectMapper 下所有雪花主键必须序列化为 JSON 字符串")
    void shouldSerializeSnowflakeIdsAsStringsInUpperVos() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        long hugeId = 1901234567890123456L;

        JsonNode defJson = mapper.readTree(mapper.writeValueAsString(
                WorkflowDefinitionVO.builder().id(hugeId).tenantId(1001L).processKey("leave").build()));
        assertThat(defJson.get("id").isTextual()).isTrue();
        assertThat(defJson.get("id").asText()).isEqualTo("1901234567890123456");
        assertThat(defJson.get("tenantId").isTextual()).isTrue();

        JsonNode instJson = mapper.readTree(mapper.writeValueAsString(
                WorkflowInstanceVO.builder().id(hugeId).tenantId(1001L).processDefId(2002L).build()));
        assertThat(instJson.get("id").isTextual()).isTrue();
        assertThat(instJson.get("processDefId").isTextual()).isTrue();

        JsonNode taskJson = mapper.readTree(mapper.writeValueAsString(
                WorkflowTaskVO.builder().id(hugeId).instanceId(3003L).tokenId(4004L).build()));
        assertThat(taskJson.get("id").isTextual()).isTrue();
        assertThat(taskJson.get("instanceId").isTextual()).isTrue();
        assertThat(taskJson.get("tokenId").isTextual()).isTrue();

        JsonNode attJson = mapper.readTree(mapper.writeValueAsString(
                WorkflowAttachmentVO.builder().fileId(hugeId).fileName("demo.pdf").build()));
        assertThat(attJson.get("fileId").isTextual()).isTrue();
        assertThat(attJson.get("fileId").asText()).isEqualTo("1901234567890123456");
    }

    @Test
    @DisplayName("WorkflowViewAssembler 应准确计算五态节点高亮、#<userId> 降级与 assigneeInactive 标记")
    void shouldBuildFiveStateNodeMapAndDetectInactiveAssignee() {
        RemoteRecipientService recipientService = mock(RemoteRecipientService.class);
        RecipientUserDTO activeUser = new RecipientUserDTO();
        activeUser.setUserId(10L);
        activeUser.setNickname("张三");
        RecipientUserDTO inactiveUser = new RecipientUserDTO();
        inactiveUser.setUserId(99L);
        inactiveUser.setNickname("已停用李四");
        when(recipientService.resolveActiveUserIdsByUserIds(eq(1001L), any(), anyInt()))
                .thenReturn(List.of(10L));
        when(recipientService.listUsersByIds(eq(1001L), any()))
                .thenReturn(List.of(activeUser, inactiveUser));

        StaticListableBeanFactory factory = new StaticListableBeanFactory(
                Map.of("recipientService", recipientService, "workflowProperties", new WorkflowProperties()));
        WorkflowViewAssembler assembler = new WorkflowViewAssembler(
                factory.getBeanProvider(RemoteRecipientService.class),
                factory.getBeanProvider(WorkflowProperties.class));

        Map<Long, RecipientUserDTO> userMap = assembler.fetchActiveUsersMap(1001L, List.of("10", "99"));
        assertThat(assembler.resolveUserDisplayName("10", userMap)).isEqualTo("张三");
        assertThat(assembler.resolveUserDisplayName("99", userMap)).isEqualTo("#99");

        WorkflowTask pendingInactive = WorkflowTask.builder()
                .id(1L).tenantId("1001").instanceId(2L).assigneeId("99").status(WorkflowTaskStatus.PENDING).build();
        WorkflowTaskVO vo = assembler.toTaskVO(pendingInactive, null, userMap, true);
        assertThat(vo.isAssigneeInactive()).isTrue();
        assertThat(vo.getAssigneeName()).isEqualTo("#99");

        ProcessGraph graph = ProcessGraph.builder()
                .nodes(List.of(
                        WorkflowNode.builder().nodeId("start").nodeType(WorkflowNodeType.START).build(),
                        WorkflowNode.builder().nodeId("t1").nodeType(WorkflowNodeType.USER_TASK).build(),
                        WorkflowNode.builder().nodeId("t2").nodeType(WorkflowNodeType.USER_TASK).build(),
                        WorkflowNode.builder().nodeId("t3").nodeType(WorkflowNodeType.USER_TASK).build(),
                        WorkflowNode.builder().nodeId("end").nodeType(WorkflowNodeType.END).build()
                )).build();
        ProcessInstance inst = ProcessInstance.builder().status(ProcessInstanceStatus.RUNNING).build();
        List<TaskHistory> histories = List.of(
                TaskHistory.builder().nodeId("t1").actionType(WorkflowActionType.APPROVE).build(),
                TaskHistory.builder().nodeId("t2").actionType(WorkflowActionType.RETURN).build()
        );
        List<ExecutionToken> tokens = List.of(
                ExecutionToken.builder().currentNodeId("t3").status(ExecutionTokenStatus.ACTIVE).build()
        );
        Map<String, String> statusMap = assembler.buildNodeStatusMap(inst, graph, tokens, List.of(), histories);
        assertThat(statusMap)
                .containsEntry("start", "COMPLETED")
                .containsEntry("t1", "COMPLETED")
                .containsEntry("t2", "RETURNED")
                .containsEntry("t3", "CURRENT")
                .containsEntry("end", "PENDING");
    }

    @Test
    @DisplayName("定义治理服务应拦截乐观锁冲突、干跑返回结构化问题且发布前阻断非法定义")
    void shouldEnforceOptimisticLockAndPublishValidation() {
        WorkflowTemplate template = mock(WorkflowTemplate.class);
        ProcessDefinitionRepository defRepo = mock(ProcessDefinitionRepository.class);
        WorkflowDefinitionValidator validator = mock(WorkflowDefinitionValidator.class);
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        WorkflowViewAssembler assembler = new WorkflowViewAssembler(
                factory.getBeanProvider(RemoteRecipientService.class),
                factory.getBeanProvider(WorkflowProperties.class));

        WorkflowDefinitionManageService service = new WorkflowDefinitionManageService(
                template, defRepo, validator, new WorkflowPresetLibrary(),
                factory.getBeanProvider(WorkflowServiceTaskHandler.class),
                factory.getBeanProvider(RemoteRecipientService.class),
                assembler);

        WorkflowOperatorContext op = new WorkflowOperatorContext(
                1001L, 1001L, 10L, "designer", false, true, true, false, false, false, false);
        ProcessDefinition existing = ProcessDefinition.builder()
                .id(1L).tenantId("1001").processKey("p1").version(3).build();
        when(defRepo.findByProcessKey("1001", "p1")).thenReturn(existing);

        WorkflowSaveDraftRequest draftReq = new WorkflowSaveDraftRequest();
        draftReq.setProcessKey("p1");
        draftReq.setName("测试流程");
        draftReq.setGraph(new ProcessGraph());
        draftReq.setVersion(2);

        assertThatThrownBy(() -> service.saveDraft(op, draftReq))
                .isInstanceOf(WorkflowException.class)
                .extracting(ex -> ((WorkflowException) ex).getCode())
                .isEqualTo(WorkflowResultCode.CONCURRENT_MODIFICATION.getCode());

        WorkflowValidateDefinitionRequest valReq = new WorkflowValidateDefinitionRequest();
        valReq.setGraph(new ProcessGraph());
        when(validator.validate(any(), any(), any(), any())).thenReturn(
                WorkflowDefinitionValidationResult.of(List.of(
                        new WorkflowDefinitionValidationIssue(
                                ExtWorkflowResultCode.FORM_SCHEMA_INVALID, "form.bad", "非法控件"))));
        WorkflowValidationVO valResult = service.validateDefinition(op, valReq);
        assertThat(valResult.isValid()).isFalse();
        assertThat(valResult.getIssues()).hasSize(1);
        assertThat(valResult.getIssues().getFirst().getCode())
                .isEqualTo(ExtWorkflowResultCode.FORM_SCHEMA_INVALID.getCode());

        doThrow(new BusinessException(ExtWorkflowResultCode.SERVICE_HANDLER_NOT_REGISTERED))
                .when(validator).assertValid(any(), any(), any(), any());
        assertThatThrownBy(() -> service.publishDefinition(op, "p1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtWorkflowResultCode.SERVICE_HANDLER_NOT_REGISTERED.getCode());
        verify(template, never()).publishDefinition(any());
    }

    @Test
    @DisplayName("监控干预服务强制校验原因非空 120013；运行服务拦截观察态 120003 与非本人任务详情 120024")
    void shouldEnforceInterveneReasonAndRuntimeSecurityGuards() {
        WorkflowTemplate template = mock(WorkflowTemplate.class);
        ProcessDefinitionRepository defRepo = mock(ProcessDefinitionRepository.class);
        ProcessDefinitionVersionRepository verRepo = mock(ProcessDefinitionVersionRepository.class);
        ProcessInstanceRepository instRepo = mock(ProcessInstanceRepository.class);
        ExecutionTokenRepository tokenRepo = mock(ExecutionTokenRepository.class);
        WorkflowTaskRepository taskRepo = mock(WorkflowTaskRepository.class);
        TaskHistoryRepository historyRepo = mock(TaskHistoryRepository.class);
        SolidWorkflowAssigneeResolver assigneeResolver = mock(SolidWorkflowAssigneeResolver.class);
        WorkflowFormReadMasker masker = mock(WorkflowFormReadMasker.class);
        DomainEventPublisher publisher = mock(DomainEventPublisher.class);
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        WorkflowViewAssembler assembler = new WorkflowViewAssembler(
                factory.getBeanProvider(RemoteRecipientService.class),
                factory.getBeanProvider(WorkflowProperties.class));

        WorkflowMonitorManageService monitorService = new WorkflowMonitorManageService(
                template, defRepo, verRepo, instRepo, tokenRepo, taskRepo, historyRepo,
                assigneeResolver, masker, publisher, assembler);

        WorkflowOperatorContext adminOp = new WorkflowOperatorContext(
                1001L, 0L, 1L, "superadmin", true, true, true, true, true, true, true);
        WorkflowAdminReassignRequest reassignReq = new WorkflowAdminReassignRequest();
        reassignReq.setTargetUserId(20L);
        reassignReq.setReason("   ");
        assertThatThrownBy(() -> monitorService.reassignTask(adminOp, 100L, reassignReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtWorkflowResultCode.INTERVENE_REASON_REQUIRED.getCode());

        WorkflowAdminTerminateRequest termReq = new WorkflowAdminTerminateRequest();
        termReq.setReason("");
        assertThatThrownBy(() -> monitorService.terminateInstance(adminOp, 200L, termReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtWorkflowResultCode.INTERVENE_REASON_REQUIRED.getCode());

        WorkflowRuntimeService runtimeService = new WorkflowRuntimeService(
                template, defRepo, verRepo, instRepo, tokenRepo, taskRepo, historyRepo,
                mock(WorkflowNodePolicySupport.class), assigneeResolver,
                mock(WorkflowInstanceAccessGuard.class), masker,
                mock(WorkflowAttachmentService.class), publisher, assembler);

        WorkflowInstanceStartRequest startReq = new WorkflowInstanceStartRequest();
        startReq.setProcessKey("leave_apply");
        assertThatThrownBy(() -> runtimeService.startProcess(adminOp, startReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtWorkflowResultCode.OBSERVATION_PERSONAL_ACTION_FORBIDDEN.getCode());

        WorkflowOperatorContext userB = new WorkflowOperatorContext(
                1001L, 1001L, 22L, "user_b", false, false, false, true, true, false, false);
        when(taskRepo.findById("1001", 300L)).thenReturn(WorkflowTask.builder()
                .id(300L).tenantId("1001").instanceId(200L).assigneeId("20").build());
        assertThatThrownBy(() -> runtimeService.getTaskDetail(userB, 300L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtWorkflowResultCode.TASK_OPERATOR_NOT_MATCH.getCode());
    }
}
