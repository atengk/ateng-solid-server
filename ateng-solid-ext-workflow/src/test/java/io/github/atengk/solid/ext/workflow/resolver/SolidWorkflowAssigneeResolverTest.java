package io.github.atengk.solid.ext.workflow.resolver;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.workflow.enums.AssigneeType;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.model.graph.AssigneeConfig;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.spi.AssigneeResolveContext;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link SolidWorkflowAssigneeResolver} 全选人类型守卫、同租户在职校验、自选候选池及汇报线单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class SolidWorkflowAssigneeResolverTest {

    private RemoteRecipientService recipientService;
    private SolidWorkflowAssigneeResolver resolver;

    @BeforeEach
    void setUp() {
        recipientService = mock(RemoteRecipientService.class);
        SolidExtWorkflowProperties properties = new SolidExtWorkflowProperties();
        properties.setMaxReportLineDepth(5);
        resolver = new SolidWorkflowAssigneeResolver(recipientService, properties);
    }

    @Test
    @DisplayName("应当接管全部 7 类标准选人并拒绝对 CUSTOM 类型启用内置旁路")
    void shouldSupportAllSevenBuiltinAssigneeTypes() {
        for (AssigneeType type : List.of(
                AssigneeType.USERS, AssigneeType.ROLES, AssigneeType.DEPT_LEADER,
                AssigneeType.REPORT_LINE, AssigneeType.FORM_FIELD, AssigneeType.STARTER,
                AssigneeType.STARTER_SELECT
        )) {
            assertThat(resolver.supports(type)).isTrue();
        }
        assertThat(resolver.supports(AssigneeType.CUSTOM)).isFalse();
    }

    @Test
    @DisplayName("USERS / FORM_FIELD / STARTER / ROLES 均必须过滤跨租户与离职停用用户")
    void shouldFilterActiveInTenantUsersAcrossBasicTypes() {
        // 1. USERS：1001 在职，1002 已停用或跨租户被过滤
        when(recipientService.resolveActiveUserIdsByUserIds(eq(2L), eq(List.of(1001L, 1002L)), anyInt()))
                .thenReturn(List.of(1001L));
        List<String> users = resolver.resolve(context(2L, "1000", "u1",
                AssigneeConfig.builder().type(AssigneeType.USERS).values(List.of("1001", "1002")).build(),
                Map.of(), Map.of()));
        assertThat(users).containsExactly("1001");

        // 2. FORM_FIELD：从嵌套表单字段提取后校验
        when(recipientService.resolveActiveUserIdsByUserIds(eq(2L), eq(List.of(2001L)), anyInt()))
                .thenReturn(List.of(2001L));
        List<String> formUsers = resolver.resolve(context(2L, "1000", "u1",
                AssigneeConfig.builder().type(AssigneeType.FORM_FIELD).formField("reviewerId").build(),
                Map.of("reviewerId", 2001L), Map.of()));
        assertThat(formUsers).containsExactly("2001");

        // 3. STARTER：仅当发起人同租户在职返回
        when(recipientService.resolveActiveUserIdsByUserIds(eq(2L), eq(List.of(1000L)), anyInt()))
                .thenReturn(List.of(1000L));
        List<String> starter = resolver.resolve(context(2L, "1000", "u1",
                AssigneeConfig.builder().type(AssigneeType.STARTER).build(),
                Map.of(), Map.of()));
        assertThat(starter).containsExactly("1000");

        // 4. ROLES：委托按角色展开在职用户
        when(recipientService.resolveActiveUserIdsByRoleIds(eq(2L), eq(List.of(50L)), anyInt()))
                .thenReturn(List.of(3001L, 3002L));
        List<String> roleUsers = resolver.resolve(context(2L, "1000", "u1",
                AssigneeConfig.builder().type(AssigneeType.ROLES).values(List.of("50")).build(),
                Map.of(), Map.of()));
        assertThat(roleUsers).containsExactly("3001", "3002");
    }

    @Test
    @DisplayName("STARTER_SELECT 超出节点候选池范围或选中已停用人员必须立即抛出 120008")
    void shouldRejectStarterSelectedOutOfCandidatePoolOrInactive() {
        AssigneeConfig roleCandidateConfig = AssigneeConfig.builder()
                .type(AssigneeType.STARTER_SELECT)
                .params(Map.of("candidateType", "ROLE", "candidateIds", List.of("80")))
                .build();
        when(recipientService.resolveActiveUserIdsByRoleIds(eq(2L), eq(List.of(80L)), anyInt()))
                .thenReturn(List.of(5001L, 5002L));
        when(recipientService.resolveActiveUserIdsByUserIds(eq(2L), eq(List.of(5001L)), anyInt()))
                .thenReturn(List.of(5001L));

        // 合法命中候选池且在职
        List<String> ok = resolver.resolve(context(2L, "1000", "approve_a",
                roleCandidateConfig, Map.of(), Map.of("approve_a", List.of("5001"))));
        assertThat(ok).containsExactly("5001");

        // 越界选择候选池外用户 9999 -> 120008
        assertThatThrownBy(() -> resolver.resolve(context(2L, "1000", "approve_a",
                roleCandidateConfig, Map.of(), Map.of("approve_a", List.of("9999")))))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.STARTER_SELECTED_ASSIGNEE_INVALID.getCode());

        // 候选池匹配但瞬间停用 -> 120008
        when(recipientService.resolveActiveUserIdsByUserIds(eq(2L), eq(List.of(5002L)), anyInt()))
                .thenReturn(List.of());
        assertThatThrownBy(() -> resolver.resolve(context(2L, "1000", "approve_a",
                roleCandidateConfig, Map.of(), Map.of("approve_a", List.of("5002")))))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.STARTER_SELECTED_ASSIGNEE_INVALID.getCode());
    }

    @Test
    @DisplayName("DEPT_LEADER 支持指定部门树本人跳过与空级向上递补；REPORT_LINE 精确支持 NTH / CHAIN 与超深拦截")
    void shouldResolveDeptLeaderUpwardFallbackAndReportLineModes() {
        // 指定子部门 120 负责人恰为发起人 1000 且开启 skipSelf=true，父部门 110 负责人为 2000
        RecipientDeptOptionDTO childDept = RecipientDeptOptionDTO.builder()
                .id(120L).parentId(110L).deptName("研发二组").leaderUserId(1000L).build();
        RecipientDeptOptionDTO parentDept = RecipientDeptOptionDTO.builder()
                .id(110L).parentId(0L).deptName("研发中心").leaderUserId(2000L).children(List.of(childDept)).build();

        when(recipientService.resolveDeptLeaderUserId(2L, 120L)).thenReturn(1000L);
        when(recipientService.resolveDeptLeaderUserId(2L, 110L)).thenReturn(2000L);
        when(recipientService.listActiveDeptOptions(2L)).thenReturn(List.of(parentDept));

        List<String> leaderFallback = resolver.resolve(context(2L, "1000", "dept_node",
                AssigneeConfig.builder()
                        .type(AssigneeType.DEPT_LEADER)
                        .values(List.of("120"))
                        .params(Map.of("skipSelf", true, "skipEmptyUpward", true))
                        .build(),
                Map.of(), Map.of()));
        assertThat(leaderFallback).containsExactly("2000");

        // REPORT_LINE NTH 第 2 级与 CHAIN 连续链
        when(recipientService.resolveReportingLineLeaderIds(2L, 1000L, 2, true, true))
                .thenReturn(List.of(2000L, 3000L));
        List<String> nth = resolver.resolve(context(2L, "1000", "rep_node",
                AssigneeConfig.builder()
                        .type(AssigneeType.REPORT_LINE)
                        .level(2)
                        .params(Map.of("mode", "NTH"))
                        .build(),
                Map.of(), Map.of()));
        assertThat(nth).containsExactly("3000");

        List<String> chain = resolver.resolve(context(2L, "1000", "rep_node",
                AssigneeConfig.builder()
                        .type(AssigneeType.REPORT_LINE)
                        .level(2)
                        .params(Map.of("mode", "CHAIN"))
                        .build(),
                Map.of(), Map.of()));
        assertThat(chain).containsExactly("2000", "3000");

        // 汇报线层级超 maxReportLineDepth=5 -> 120023
        assertThatThrownBy(() -> resolver.resolve(context(2L, "1000", "rep_node",
                AssigneeConfig.builder().type(AssigneeType.REPORT_LINE).level(6).build(),
                Map.of(), Map.of())))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.REPORT_LINE_DEPTH_EXCEEDED.getCode());

        // 转办/抄送目标人在当前租户已停用 -> 120009
        when(recipientService.resolveActiveUserIdsByUserIds(eq(2L), eq(List.of(777L)), anyInt()))
                .thenReturn(List.of());
        assertThatThrownBy(() -> resolver.assertActiveUsersInTenant(2L, List.of(777L)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.ASSIGNEE_NOT_ACTIVE_IN_TENANT.getCode());
    }

    private static AssigneeResolveContext context(
            Long tenantId,
            String starterId,
            String nodeId,
            AssigneeConfig config,
            Map<String, Object> formData,
            Map<String, List<String>> starterSelected
    ) {
        return AssigneeResolveContext.builder()
                .tenantId(String.valueOf(tenantId))
                .starterId(starterId)
                .node(WorkflowNode.builder().nodeId(nodeId).nodeType(WorkflowNodeType.USER_TASK).build())
                .assigneeConfig(config)
                .formData(formData)
                .starterSelectedAssignees(starterSelected)
                .build();
    }
}
