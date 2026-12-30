package io.github.atengk.solid.ext.workflow.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.WorkflowTaskStatus;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.boot.workflow.spi.repository.WorkflowTaskRepository;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.request.WorkflowBatchApproveRequest;
import io.github.atengk.solid.ext.workflow.search.ExtWorkflowGlobalSearchProvider;
import io.github.atengk.solid.ext.workflow.security.WorkflowFormReadMasker;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowBatchApproveResultVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link WorkflowBatchApproveService} 快捷批量同意编排与 {@link ExtWorkflowGlobalSearchProvider} 检索单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class WorkflowDesktopSyncFeaturesTest {

    @Test
    @DisplayName("快捷批量同意应拦截观察态(120003)、超20条上限(120027)，并在混合批次中单条隔离必填校验失败(120026)")
    void shouldIsolateFailuresInBatchApproveAndEnforceGuards() {
        WorkflowRuntimeService runtimeService = mock(WorkflowRuntimeService.class);
        WorkflowTaskRepository taskRepo = mock(WorkflowTaskRepository.class);
        ProcessInstanceRepository instRepo = mock(ProcessInstanceRepository.class);
        ProcessDefinitionVersionRepository verRepo = mock(ProcessDefinitionVersionRepository.class);
        WorkflowFormReadMasker masker = new WorkflowFormReadMasker();
        StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();

        WorkflowBatchApproveService service = new WorkflowBatchApproveService(
                runtimeService, taskRepo, instRepo, verRepo, masker,
                emptyFactory.getBeanProvider(PlatformTransactionManager.class)
        );

        WorkflowOperatorContext observerOp = new WorkflowOperatorContext(
                1001L, 0L, 1L, "superadmin", true, true, true, true, true, true, true);
        WorkflowBatchApproveRequest obsReq = new WorkflowBatchApproveRequest();
        obsReq.setTaskIds(List.of(1L));
        assertThatThrownBy(() -> service.batchApprove(observerOp, obsReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.OBSERVATION_PERSONAL_ACTION_FORBIDDEN.getCode());

        WorkflowOperatorContext approver = new WorkflowOperatorContext(
                1001L, 1001L, 20L, "approver", false, false, false, false, true, false, false);
        WorkflowBatchApproveRequest overLimitReq = new WorkflowBatchApproveRequest();
        overLimitReq.setTaskIds(LongStream.rangeClosed(1, 21).boxed().toList());
        assertThatThrownBy(() -> service.batchApprove(approver, overLimitReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.WORKFLOW_BATCH_APPROVE_LIMIT_EXCEEDED.getCode());

        // 混合批次：101(无必填成功)、102(含顶层必填返 120026)、103(非本人任务返 120024)、104(子表父级 READONLY 忽略子列必填成功)
        when(taskRepo.findById("1001", 101L)).thenReturn(WorkflowTask.builder()
                .id(101L).tenantId("1001").instanceId(1001L).nodeId("n_ok").assigneeId("20").status(WorkflowTaskStatus.PENDING).build());
        when(taskRepo.findById("1001", 102L)).thenReturn(WorkflowTask.builder()
                .id(102L).tenantId("1001").instanceId(1002L).nodeId("n_req").assigneeId("20").status(WorkflowTaskStatus.PENDING).build());
        when(taskRepo.findById("1001", 103L)).thenReturn(WorkflowTask.builder()
                .id(103L).tenantId("1001").instanceId(1003L).nodeId("n_ok").assigneeId("99").status(WorkflowTaskStatus.PENDING).build());
        when(taskRepo.findById("1001", 104L)).thenReturn(WorkflowTask.builder()
                .id(104L).tenantId("1001").instanceId(1004L).nodeId("n_sub_ro").assigneeId("20").status(WorkflowTaskStatus.PENDING).build());

        when(instRepo.findById("1001", 1001L)).thenReturn(ProcessInstance.builder()
                .id(1001L).tenantId("1001").processKey("p_demo").versionNo(1).build());
        when(instRepo.findById("1001", 1002L)).thenReturn(ProcessInstance.builder()
                .id(1002L).tenantId("1001").processKey("p_demo").versionNo(1).build());
        when(instRepo.findById("1001", 1004L)).thenReturn(ProcessInstance.builder()
                .id(1004L).tenantId("1001").processKey("p_demo").versionNo(1).build());

        when(verRepo.findByProcessKeyAndVersion("1001", "p_demo", 1)).thenReturn(ProcessDefinitionVersion.builder()
                .processKey("p_demo")
                .versionNo(1)
                .fieldPermissions(Map.of(
                        "n_ok", Map.of("reason", FieldPermission.READONLY),
                        "n_req", Map.of("auditOpinion", FieldPermission.REQUIRED),
                        "n_sub_ro", Map.of("items", FieldPermission.READONLY, "items.amount", FieldPermission.REQUIRED)
                ))
                .build());

        when(runtimeService.approveTask(eq(approver), eq(101L), any())).thenReturn(WorkflowInstanceVO.builder()
                .id(1001L).status(ProcessInstanceStatus.APPROVED).build());
        when(runtimeService.approveTask(eq(approver), eq(104L), any())).thenReturn(WorkflowInstanceVO.builder()
                .id(1004L).status(ProcessInstanceStatus.APPROVED).build());

        WorkflowBatchApproveRequest mixReq = new WorkflowBatchApproveRequest();
        mixReq.setTaskIds(List.of(101L, 102L, 103L, 104L, 101L));
        mixReq.setComment("批量同意");

        WorkflowBatchApproveResultVO res = service.batchApprove(approver, mixReq);
        assertThat(res.getTotalCount()).isEqualTo(4);
        assertThat(res.getSuccessCount()).isEqualTo(2);
        assertThat(res.getFailCount()).isEqualTo(2);
        assertThat(res.getItems().get(0).isSuccess()).isTrue();
        assertThat(res.getItems().get(1).isSuccess()).isFalse();
        assertThat(res.getItems().get(1).getCode())
                .isEqualTo(ExtWorkflowResultCode.WORKFLOW_BATCH_APPROVE_REQUIRED_FIELDS.getCode());
        assertThat(res.getItems().get(2).isSuccess()).isFalse();
        assertThat(res.getItems().get(2).getCode())
                .isEqualTo(ExtWorkflowResultCode.TASK_OPERATOR_NOT_MATCH.getCode());
        assertThat(res.getItems().get(3).isSuccess()).isTrue();
    }

    @Test
    @DisplayName("ExtWorkflowGlobalSearchProvider 应强锁定 ownerTenantId、校验权限与套餐并输出安全深链")
    void shouldSearchWorkflowLockedToOwnerTenantAndPermissions() {
        WorkflowTaskRepository taskRepo = mock(WorkflowTaskRepository.class);
        ProcessInstanceRepository instRepo = mock(ProcessInstanceRepository.class);
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        RemoteExtensionService extService = mock(RemoteExtensionService.class);
        when(extService.resolveTenantGrantedExtensions(1001L, List.of("workflow"))).thenReturn(List.of("workflow"));
        when(extService.resolveTenantGrantedExtensions(2002L, List.of("workflow"))).thenReturn(List.of());

        StaticListableBeanFactory factory = new StaticListableBeanFactory(
                Map.of("tenantProps", tenantProps, "extService", extService));
        ExtWorkflowGlobalSearchProvider provider = new ExtWorkflowGlobalSearchProvider(
                taskRepo,
                instRepo,
                factory.getBeanProvider(SolidTenantProperties.class),
                factory.getBeanProvider(RemoteExtensionService.class)
        );

        assertThat(provider.getCategory()).isEqualTo(SolidGlobalSearchCategories.WORKFLOW);
        assertThat(provider.getOrder()).isEqualTo(20);
        assertThat(provider.isEnabledFor(new SolidGlobalSearchContext(
                1001L, 1001L, 20L, Set.of("ext:workflow:approve"), Set.of("workflow")))).isTrue();
        assertThat(provider.isEnabledFor(new SolidGlobalSearchContext(
                1001L, 1001L, 20L, Set.of("system:user:list"), Set.of("workflow")))).isFalse();
        assertThat(provider.isEnabledFor(new SolidGlobalSearchContext(
                2002L, 2002L, 20L, Set.of("ext:workflow:approve"), Set.of("workflow")))).isFalse();

        LocalDateTime now = LocalDateTime.of(2026, 12, 30, 10, 0, 0);
        when(taskRepo.findTodoPage(eq("1001"), any())).thenReturn(PageResult.of(
                List.of(WorkflowTask.builder()
                        .id(301L).tenantId("1001").instanceId(801L).nodeId("dept").nodeName("部门审批")
                        .assigneeId("20").status(WorkflowTaskStatus.PENDING).createTime(now).build()),
                1, 1, 50, 1));
        when(instRepo.findById("1001", 801L)).thenReturn(ProcessInstance.builder()
                .id(801L).tenantId("1001").processKey("expense").title("差旅报销审批").status(ProcessInstanceStatus.RUNNING).build());
        when(instRepo.findPage(eq("1001"), any())).thenReturn(PageResult.of(
                List.of(ProcessInstance.builder()
                        .id(802L).tenantId("1001").processKey("expense").title("季度报销申请")
                        .starterId("20").status(ProcessInstanceStatus.APPROVED)
                        .startTime(now.minusHours(1)).endTime(now.minusMinutes(10)).build()),
                1, 1, 5, 1));

        SolidGlobalSearchQuery query = new SolidGlobalSearchQuery(
                1001L, 9999L, 20L, Set.of("ext:workflow:approve", "ext:workflow:start"), "报销", 5);
        List<SolidGlobalSearchHit> hits = provider.search(query);
        assertThat(hits).hasSize(2);
        assertThat(hits.get(0).id()).isEqualTo("task:301");
        assertThat(hits.get(0).bizUrl()).isEqualTo("/ext/workflow/workbench?tab=todo&instanceId=801&taskId=301");
        assertThat(hits.get(1).id()).isEqualTo("instance:802");
        assertThat(hits.get(1).bizUrl()).isEqualTo("/ext/workflow/workbench?tab=started&instanceId=802");

        verify(taskRepo).findTodoPage(eq("1001"), any());
    }
}
