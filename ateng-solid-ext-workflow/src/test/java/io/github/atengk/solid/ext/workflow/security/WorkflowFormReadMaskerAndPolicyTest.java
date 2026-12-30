package io.github.atengk.solid.ext.workflow.security;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.workflow.enums.CcReadStatus;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.model.domain.CcRecord;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.TaskHistory;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.model.vo.ReturnableNodeVO;
import io.github.atengk.boot.workflow.spi.repository.CcRecordRepository;
import io.github.atengk.boot.workflow.spi.repository.WorkflowTaskRepository;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowNodePolicySupport;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 读侧四视角 {@code HIDDEN} 剥离仲裁、节点动作策略、发起范围、IDOR 与观察态隔离测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class WorkflowFormReadMaskerAndPolicyTest {

    private final WorkflowFormReadMasker masker = new WorkflowFormReadMasker();

    @Test
    @DisplayName("四视角读侧剥离应当精准覆盖顶层字段与 subform.childKey 二级列权限")
    void shouldMaskHiddenFieldsAcrossAllFourPerspectives() {
        ProcessGraph graph = ProcessGraph.builder()
                .nodes(List.of(
                        WorkflowNode.builder().nodeId("start").nodeType(WorkflowNodeType.START).build(),
                        WorkflowNode.builder().nodeId("finance").nodeType(WorkflowNodeType.USER_TASK).build(),
                        WorkflowNode.builder().nodeId("legal").nodeType(WorkflowNodeType.USER_TASK).build(),
                        WorkflowNode.builder().nodeId("cc_hr").nodeType(WorkflowNodeType.CC_TASK).build()
                ))
                .build();

        Map<String, Map<String, FieldPermission>> permissions = Map.of(
                "start", Map.of(
                        "subject", FieldPermission.REQUIRED,
                        "salary", FieldPermission.HIDDEN,
                        "items", FieldPermission.EDITABLE,
                        "items.unitPrice", FieldPermission.EDITABLE
                ),
                "finance", Map.of(
                        "subject", FieldPermission.READONLY,
                        "salary", FieldPermission.READONLY,
                        "items", FieldPermission.READONLY,
                        "items.unitPrice", FieldPermission.READONLY
                ),
                "legal", Map.of(
                        "subject", FieldPermission.READONLY,
                        "salary", FieldPermission.HIDDEN,
                        "items", FieldPermission.READONLY,
                        "items.unitPrice", FieldPermission.HIDDEN
                ),
                "cc_hr", Map.of(
                        "subject", FieldPermission.READONLY,
                        "salary", FieldPermission.HIDDEN,
                        "items", FieldPermission.READONLY,
                        "items.unitPrice", FieldPermission.HIDDEN
                )
        );
        ProcessDefinitionVersion version = ProcessDefinitionVersion.builder()
                .graph(graph)
                .fieldPermissions(permissions)
                .build();

        Map<String, Object> rawFormData = Map.of(
                "subject", "年度设备采购",
                "salary", 30000,
                "items", List.of(Map.of("name", "服务器", "unitPrice", 15000))
        );

        // 1. 待办办理视角（legal）：顶层 salary 与子表列 items.unitPrice 必须均被剥离
        Map<String, Object> legalTaskForm = masker.maskForTask(version, "legal", rawFormData);
        assertThat(legalTaskForm).containsOnlyKeys("subject", "items");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> legalRows = (List<Map<String, Object>>) legalTaskForm.get("items");
        assertThat(legalRows).hasSize(1);
        assertThat(legalRows.get(0)).containsOnlyKeys("name").doesNotContainKey("unitPrice");

        // 2. 个人实例可见并集视角：既是 starter（salary=HIDDEN）又经办过 finance（salary=READONLY） -> salary 保留
        WorkflowParticipantView mixedParticipant = new WorkflowParticipantView(
                true, java.util.Set.of("finance"), java.util.Set.of(), false);
        Map<String, Object> mixedView = masker.maskForPersonalInstance(version, mixedParticipant, rawFormData);
        assertThat(mixedView).containsKeys("subject", "salary", "items");

        // 仅作为 starter（在 START 配为 salary=HIDDEN）且未参与后续节点 -> salary 被剥离
        WorkflowParticipantView starterOnly = new WorkflowParticipantView(
                true, java.util.Set.of(), java.util.Set.of(), false);
        Map<String, Object> starterView = masker.maskForPersonalInstance(version, starterOnly, rawFormData);
        assertThat(starterView).doesNotContainKey("salary");

        // 3. 人工抄送最小权限：任意节点曾标记 HIDDEN（salary 与 items.unitPrice）均应被剥离
        WorkflowParticipantView manualCc = new WorkflowParticipantView(
                false, java.util.Set.of(), java.util.Set.of(), true);
        Map<String, Object> ccView = masker.maskForPersonalInstance(version, manualCc, rawFormData);
        assertThat(ccView).doesNotContainKey("salary");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ccRows = (List<Map<String, Object>>) ccView.get("items");
        assertThat(ccRows.get(0)).doesNotContainKey("unitPrice");
        assertThat(WorkflowFormReadMasker.isFieldHidden(
                masker.computePersonalEffectivePermissions(version, manualCc), "items.unitPrice")).isTrue();

        // 4. 监控全量视角：保留完整字段且不共享底层引用
        Map<String, Object> monitorView = masker.maskForMonitor(rawFormData);
        assertThat(monitorView).containsKeys("subject", "salary", "items");
    }

    @Test
    @DisplayName("节点动作策略、可退回范围收窄、START 发起范围、IDOR 与观察态拦截应全部生效")
    void shouldEnforceNodePoliciesStarterScopeIdorAndObservationGuard() {
        RemoteRecipientService recipientService = mock(RemoteRecipientService.class);
        WorkflowNodePolicySupport policySupport = new WorkflowNodePolicySupport(recipientService);

        WorkflowNode restrictedNode = WorkflowNode.builder()
                .nodeId("node_3")
                .nodeType(WorkflowNodeType.USER_TASK)
                .properties(Map.of(
                        "allowReject", false,
                        "allowReturn", true,
                        "returnScope", "PREVIOUS",
                        "allowTransfer", false,
                        "allowCc", false
                ))
                .build();

        assertThatThrownBy(() -> policySupport.assertActionAllowed(restrictedNode, WorkflowActionType.REJECT))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.NODE_ACTION_DISABLED.getCode());
        assertThatThrownBy(() -> policySupport.assertActionAllowed(restrictedNode, WorkflowActionType.TRANSFER))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.NODE_ACTION_DISABLED.getCode());
        assertThatThrownBy(() -> policySupport.assertActionAllowed(restrictedNode, WorkflowActionType.CC))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.NODE_ACTION_DISABLED.getCode());

        List<ReturnableNodeVO> engineReturnable = List.of(
                ReturnableNodeVO.builder().nodeId("start").nodeType(WorkflowNodeType.START).build(),
                ReturnableNodeVO.builder().nodeId("node_1").nodeType(WorkflowNodeType.USER_TASK).build(),
                ReturnableNodeVO.builder().nodeId("node_2").nodeType(WorkflowNodeType.USER_TASK).build()
        );
        List<TaskHistory> histories = List.of(
                TaskHistory.builder().nodeId("node_1").actionType(WorkflowActionType.APPROVE).build(),
                TaskHistory.builder().nodeId("node_2").actionType(WorkflowActionType.APPROVE).build()
        );
        List<ReturnableNodeVO> prevOnly = policySupport.filterReturnableNodes(restrictedNode, engineReturnable, histories);
        assertThat(prevOnly).extracting(ReturnableNodeVO::getNodeId).containsExactly("node_2");

        assertThatThrownBy(() -> policySupport.assertReturnTargetAllowed(
                restrictedNode, "start", engineReturnable, histories))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.NODE_ACTION_DISABLED.getCode());

        // START 节点部门发起范围限制 -> 非法用户抛 120007
        ProcessGraph deptScopedGraph = ProcessGraph.builder()
                .nodes(List.of(WorkflowNode.builder()
                        .nodeId("start")
                        .nodeType(WorkflowNodeType.START)
                        .properties(Map.of("starterScopeType", "DEPT", "starterScopeIds", List.of("10")))
                        .build()))
                .build();
        when(recipientService.resolveActiveUserIdsByDeptIds(eq(2L), eq(List.of(10L)), anyInt()))
                .thenReturn(List.of(1001L));
        assertThatCode(() -> policySupport.assertStarterAllowed(2L, 1001L, deptScopedGraph)).doesNotThrowAnyException();
        assertThatThrownBy(() -> policySupport.assertStarterAllowed(2L, 9999L, deptScopedGraph))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.WORKFLOW_STARTER_SCOPE_DENIED.getCode());

        // IDOR 与观察态拦截
        WorkflowTaskRepository taskRepo = mock(WorkflowTaskRepository.class);
        CcRecordRepository ccRepo = mock(CcRecordRepository.class);
        WorkflowInstanceAccessGuard accessGuard = new WorkflowInstanceAccessGuard(taskRepo, ccRepo);

        ProcessInstance instance = ProcessInstance.builder()
                .id(88L).tenantId("2").starterId("1001").status(ProcessInstanceStatus.RUNNING).build();
        when(taskRepo.listByInstanceId("2", 88L))
                .thenReturn(List.of(WorkflowTask.builder().nodeId("node_1").assigneeId("1002").build()));
        when(ccRepo.findPage(eq("2"), any())).thenReturn(PageResult.of(
                List.of(CcRecord.builder().receiverId("1003").readStatus(CcReadStatus.UNREAD).build()), 1, 1, 200, 1));

        assertThatThrownBy(() -> accessGuard.assertCanAccessInstance("2", instance, null, 8888L, false))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.WORKFLOW_INSTANCE_ACCESS_DENIED.getCode());
        assertThatCode(() -> accessGuard.assertCanAccessInstance("2", instance, null, 8888L, true))
                .doesNotThrowAnyException();
        assertThat(accessGuard.resolveParticipation("2", instance, null, 1002L).taskNodeIds()).containsExactly("node_1");

        assertThatThrownBy(() -> WorkflowContextSupport.assertNotObservationForPersonalAction(0L, 2L))
                .isInstanceOf(BusinessException.class).extracting("code")
                .isEqualTo(ExtWorkflowResultCode.OBSERVATION_PERSONAL_ACTION_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("必填预判应当对齐底座口径：顶层或可写子表子列 REQUIRED 不可快批，子表父级 READONLY/HIDDEN 时忽略子列 REQUIRED")
    void shouldEvaluateEffectiveRequiredFieldsMatchingFoundationGuard() {
        ProcessDefinitionVersion version = ProcessDefinitionVersion.builder()
                .fieldPermissions(Map.of(
                        "node_plain", Map.of("reason", FieldPermission.READONLY, "note", FieldPermission.EDITABLE),
                        "node_top_req", Map.of("reason", FieldPermission.READONLY, "opinion", FieldPermission.REQUIRED),
                        "node_sub_writable_req", Map.of("items", FieldPermission.EDITABLE, "items.price", FieldPermission.REQUIRED),
                        "node_sub_readonly_parent", Map.of("items", FieldPermission.READONLY, "items.price", FieldPermission.REQUIRED),
                        "node_sub_hidden_parent", Map.of("items", FieldPermission.HIDDEN, "items.price", FieldPermission.REQUIRED)
                ))
                .build();

        assertThat(masker.hasEffectiveRequiredFields(version, "node_plain")).isFalse();
        assertThat(masker.isQuickApproveAllowed(version, "node_plain")).isTrue();

        assertThat(masker.hasEffectiveRequiredFields(version, "node_top_req")).isTrue();
        assertThat(masker.isQuickApproveAllowed(version, "node_top_req")).isFalse();

        assertThat(masker.hasEffectiveRequiredFields(version, "node_sub_writable_req")).isTrue();
        assertThat(masker.isQuickApproveAllowed(version, "node_sub_writable_req")).isFalse();

        // 父级 READONLY 或 HIDDEN 时，子列 REQUIRED 按底座口径忽略，允许快捷批量同意
        assertThat(masker.hasEffectiveRequiredFields(version, "node_sub_readonly_parent")).isFalse();
        assertThat(masker.isQuickApproveAllowed(version, "node_sub_readonly_parent")).isTrue();

        assertThat(masker.hasEffectiveRequiredFields(version, "node_sub_hidden_parent")).isFalse();
        assertThat(masker.isQuickApproveAllowed(version, "node_sub_hidden_parent")).isTrue();
    }
}
