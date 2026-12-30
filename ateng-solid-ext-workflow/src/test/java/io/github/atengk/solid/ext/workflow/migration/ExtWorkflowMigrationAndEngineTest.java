package io.github.atengk.solid.ext.workflow.migration;

import io.github.atengk.boot.workflow.core.DefaultWorkflowConditionEvaluator;
import io.github.atengk.boot.workflow.enums.EmptyAssigneePolicy;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.model.request.ApproveTaskRequest;
import io.github.atengk.boot.workflow.model.request.SaveProcessDefinitionRequest;
import io.github.atengk.boot.workflow.model.request.WorkflowTaskQuery;
import io.github.atengk.boot.workflow.model.vo.ProcessInstanceVO;
import io.github.atengk.boot.workflow.model.vo.WorkflowTaskVO;
import io.github.atengk.boot.workflow.properties.WorkflowProperties;
import io.github.atengk.boot.workflow.repository.memory.InMemoryCcRecordRepository;
import io.github.atengk.boot.workflow.repository.memory.InMemoryExecutionTokenRepository;
import io.github.atengk.boot.workflow.repository.memory.InMemoryProcessDefinitionRepository;
import io.github.atengk.boot.workflow.repository.memory.InMemoryProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.repository.memory.InMemoryProcessInstanceRepository;
import io.github.atengk.boot.workflow.repository.memory.InMemoryTaskHistoryRepository;
import io.github.atengk.boot.workflow.repository.memory.InMemoryWorkflowStore;
import io.github.atengk.boot.workflow.repository.memory.InMemoryWorkflowTaskRepository;
import io.github.atengk.boot.workflow.repository.memory.InMemoryWorkflowTransactionExecutor;
import io.github.atengk.boot.workflow.spi.LocalWorkflowLockProvider;
import io.github.atengk.boot.workflow.template.WorkflowTemplate;
import io.github.atengk.solid.common.event.DomainEvent;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.ext.workflow.api.command.WorkflowRemoteStartCommand;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteHistoryDTO;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteInstanceDTO;
import io.github.atengk.solid.ext.workflow.api.event.WorkflowStatusChangedEvent;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.handler.AmountRiskTagServiceTaskHandler;
import io.github.atengk.solid.ext.workflow.preset.WorkflowPresetDefinition;
import io.github.atengk.solid.ext.workflow.preset.WorkflowPresetLibrary;
import io.github.atengk.solid.ext.workflow.resolver.SolidWorkflowAssigneeResolver;
import io.github.atengk.solid.ext.workflow.service.DefaultRemoteWorkflowService;
import io.github.atengk.solid.ext.workflow.spi.SolidWorkflowOperatorProvider;
import io.github.atengk.solid.ext.workflow.spi.SolidWorkflowTenantProvider;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;
import io.github.atengk.solid.ext.workflow.support.WorkflowNodePolicySupport;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 单轨双库（H2 MySQL & PostgreSQL）幂等迁移、预设端到端引擎流转与 {@link DefaultRemoteWorkflowService} 集成测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtWorkflowMigrationAndEngineTest {

    @Test
    @DisplayName("H2 MySQL 与 PostgreSQL 双兼容模式均应幂等初始化 9 张工作流表（含 V1.0.1 常用审批语）与 59000~59401 菜单种子")
    void shouldExecuteDualDialectMigrationsIdempotently() throws Exception {
        verifyDialectMigration("jdbc:h2:mem:ext_wf_mysql;MODE=MySQL;DB_CLOSE_DELAY=-1",
                List.of(
                        "db/migration/ext_workflow/mysql/V1.0.0__ext_workflow_init.sql",
                        "db/migration/ext_workflow/mysql/V1.0.1__ext_workflow_approval_phrase.sql"
                ));
        verifyDialectMigration("jdbc:h2:mem:ext_wf_pg;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                List.of(
                        "db/migration/ext_workflow/postgresql/V1.0.0__ext_workflow_init.sql",
                        "db/migration/ext_workflow/postgresql/V1.0.1__ext_workflow_approval_phrase.sql"
                ));
    }

    @Test
    @DisplayName("费用报销预设全链路端到端流转：SERVICE_TASK 打标 -> Fork 并行会签/或签 -> Join 归档 & FAIL_FAST")
    void shouldExecuteExpenseClaimPresetAndRemoteServiceEndToEnd() {
        RemoteRecipientService recipientService = mock(RemoteRecipientService.class);
        when(recipientService.resolveActiveUserIdsByUserIds(eq(2L), eq(List.of(1001L)), anyInt()))
                .thenReturn(List.of(1001L));
        when(recipientService.resolveActiveUserIdsByUserIds(eq(2L), eq(List.of(1005L)), anyInt()))
                .thenReturn(List.of(1005L));
        when(recipientService.resolveReportingLineLeaderIds(2L, 1001L, 5, true, true))
                .thenReturn(List.of(2001L, 3001L));
        when(recipientService.resolveReportingLineLeaderIds(2L, 1001L, 2, true, true))
                .thenReturn(List.of(2001L, 3001L));
        when(recipientService.resolveReportingLineLeaderIds(2L, 1005L, 5, true, true))
                .thenReturn(List.of());

        SolidExtWorkflowProperties extProps = new SolidExtWorkflowProperties();
        SolidWorkflowAssigneeResolver assigneeResolver = new SolidWorkflowAssigneeResolver(recipientService, extProps);
        WorkflowNodePolicySupport policySupport = new WorkflowNodePolicySupport(recipientService);
        WorkflowProperties wfProps = new WorkflowProperties();
        wfProps.setDefaultEmptyAssigneePolicy(EmptyAssigneePolicy.FAIL_FAST);
        wfProps.getCondition().setSpelEnabled(false);

        InMemoryWorkflowStore store = new InMemoryWorkflowStore(500);
        InMemoryProcessDefinitionVersionRepository versionRepo = new InMemoryProcessDefinitionVersionRepository(store);
        InMemoryProcessInstanceRepository instanceRepo = new InMemoryProcessInstanceRepository(store);
        StaticListableBeanFactory emptyBeans = new StaticListableBeanFactory();

        WorkflowTemplate template = new WorkflowTemplate(
                wfProps,
                new InMemoryProcessDefinitionRepository(store),
                versionRepo,
                instanceRepo,
                new InMemoryExecutionTokenRepository(store),
                new InMemoryWorkflowTaskRepository(store),
                new InMemoryTaskHistoryRepository(store),
                new InMemoryCcRecordRepository(store),
                new SolidWorkflowTenantProvider(emptyBeans.getBeanProvider(io.github.atengk.solid.common.properties.SolidTenantProperties.class)),
                new SolidWorkflowOperatorProvider(),
                List.of(assigneeResolver),
                new DefaultWorkflowConditionEvaluator(wfProps),
                List.of(new AmountRiskTagServiceTaskHandler()),
                event -> {
                },
                new LocalWorkflowLockProvider(),
                new InMemoryWorkflowTransactionExecutor(store),
                null,
                Clock.systemUTC()
        );

        List<DomainEvent> capturedEvents = new ArrayList<>();
        DomainEventPublisher eventPublisher = new DomainEventPublisher() {
            @Override
            public void publish(DomainEvent event) {
                capturedEvents.add(event);
            }

            @Override
            public void publishAfterCommit(DomainEvent event) {
                capturedEvents.add(event);
            }
        };

        DefaultRemoteWorkflowService remoteService = new DefaultRemoteWorkflowService(
                template, versionRepo, instanceRepo, policySupport, assigneeResolver, null, eventPublisher);

        WorkflowPresetDefinition preset = new WorkflowPresetLibrary().getPreset(WorkflowPresetLibrary.PRESET_EXPENSE_CLAIM);
        WorkflowExecutionContextHolder.runWith(2L, 9001L, () -> {
            template.saveDraft(SaveProcessDefinitionRequest.builder()
                    .processKey("expense_test")
                    .name(preset.name())
                    .category(preset.category())
                    .graph(preset.graph())
                    .formSchema(preset.formSchema())
                    .fieldPermissions(preset.fieldPermissions())
                    .policy(preset.policy())
                    .build());
            template.publishDefinition("expense_test");
            return null;
        });

        // 1. 高额 8000 发起 -> 自动打标 riskLevel=HIGH -> Fork 产生 finance_sign(2001) 与 legal_sign(3001) 待办
        WorkflowRemoteInstanceDTO started = remoteService.startProcess(WorkflowRemoteStartCommand.builder()
                .tenantId(2L)
                .starterUserId(1001L)
                .processKey("expense_test")
                .bizType("EXPENSE")
                .bizKey("BX-20261215-001")
                .title("差旅报销单")
                .formData(Map.of(
                        "subject", "华东客户拜访",
                        "amount", 8000,
                        "items", List.of(Map.of("category", "TRAVEL", "itemAmount", 8000, "note", "机票住宿"))
                ))
                .ccUserIds(List.of(1005L))
                .build());

        assertThat(started.getStatus()).isEqualTo(ProcessInstanceStatus.RUNNING.name());
        assertThat(started.getVariables()).containsEntry("riskLevel", "HIGH");
        assertThat(started.getBizType()).isEqualTo("EXPENSE");
        assertThat(started.getBizKey()).isEqualTo("BX-20261215-001");
        assertThat(capturedEvents).hasSize(1);
        assertThat(capturedEvents.get(0)).isInstanceOf(WorkflowStatusChangedEvent.class);

        // 验证 legal_sign 视角读取表单剥离了顶层 amount 与子表列 items.itemAmount
        WorkflowExecutionContextHolder.runWith(2L, 3001L, () -> {
            List<WorkflowTaskVO> legalTasks = template.pageTodoTasks(new WorkflowTaskQuery()).getRecords();
            assertThat(legalTasks).hasSize(1);
            Map<String, Object> legalVisible = template.getTaskVisibleFormData(legalTasks.get(0).getId());
            assertThat(legalVisible).doesNotContainKey("amount");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) legalVisible.get("items");
            assertThat(rows.get(0)).doesNotContainKey("itemAmount").containsEntry("category", "TRAVEL");
            return null;
        });

        // 审批人 2001 与 3001 依次通过 -> Join 汇聚完结
        WorkflowExecutionContextHolder.runWith(2L, 2001L, () -> {
            WorkflowTaskVO task = template.pageTodoTasks(new WorkflowTaskQuery()).getRecords().get(0);
            template.approveTask(ApproveTaskRequest.builder().taskId(task.getId()).comment("财务同意").build());
            return null;
        });
        ProcessInstanceVO afterJoin = WorkflowExecutionContextHolder.runWith(2L, 3001L, () -> {
            WorkflowTaskVO task = template.pageTodoTasks(new WorkflowTaskQuery()).getRecords().get(0);
            return template.approveTask(ApproveTaskRequest.builder().taskId(task.getId()).comment("法务合规").build());
        });
        assertThat(afterJoin.getStatus()).isEqualTo(ProcessInstanceStatus.APPROVED);

        List<WorkflowRemoteHistoryDTO> histories = remoteService.listTaskHistories(2L, started.getId());
        assertThat(histories).isNotEmpty();

        // 2. 空审批人 1005 无汇报线负责人 -> 严格按 FAIL_FAST 回滚阻断发起
        assertThatThrownBy(() -> remoteService.startProcess(WorkflowRemoteStartCommand.builder()
                .tenantId(2L)
                .starterUserId(1005L)
                .processKey("expense_test")
                .bizType("EXPENSE")
                .bizKey("BX-EMPTY-FAIL")
                .formData(Map.of(
                        "subject", "无主管测试",
                        "amount", 1000,
                        "items", List.of(Map.of("category", "OFFICE", "itemAmount", 1000))
                ))
                .build()))
                .isInstanceOf(RuntimeException.class);
    }

    private static void verifyDialectMigration(String jdbcUrl, List<String> scriptClasspaths) throws Exception {
        try (Connection conn = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS sys_menu (
                        id BIGINT NOT NULL PRIMARY KEY,
                        parent_id BIGINT NOT NULL,
                        menu_type VARCHAR(8) NOT NULL,
                        title VARCHAR(100) NOT NULL,
                        name VARCHAR(100),
                        path VARCHAR(255),
                        component VARCHAR(255),
                        redirect VARCHAR(255),
                        perms VARCHAR(100),
                        icon VARCHAR(100),
                        sort INT,
                        visible INT,
                        status INT,
                        keep_alive INT,
                        is_external INT,
                        platform_only INT,
                        create_by VARCHAR(64),
                        create_time TIMESTAMP,
                        update_by VARCHAR(64),
                        update_time TIMESTAMP,
                        deleted BIGINT NOT NULL DEFAULT 0
                    )
                    """);

            // 连续重复执行两次验证全量脚本（V1.0.0 + V1.0.1）幂等无报错
            for (String scriptClasspath : scriptClasspaths) {
                ClassPathResource resource = new ClassPathResource(scriptClasspath);
                ScriptUtils.executeSqlScript(conn, resource);
                ScriptUtils.executeSqlScript(conn, resource);
            }

            Set<String> tables = new HashSet<>();
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' OR TABLE_SCHEMA = 'public'")) {
                while (rs.next()) {
                    tables.add(rs.getString(1).toLowerCase());
                }
            }
            assertThat(tables).contains(
                    "ext_wf_process_def",
                    "ext_wf_process_def_version",
                    "ext_wf_instance",
                    "ext_wf_execution_token",
                    "ext_wf_task",
                    "ext_wf_task_history",
                    "ext_wf_cc_record",
                    "ext_wf_attachment",
                    "ext_wf_approval_phrase"
            );

            try (ResultSet rs = stmt.executeQuery(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 59000 AND 59401")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(7);
            }
        }
    }
}
