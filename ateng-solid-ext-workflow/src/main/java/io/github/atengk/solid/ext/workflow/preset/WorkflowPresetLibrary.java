package io.github.atengk.solid.ext.workflow.preset;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.workflow.enums.AndSignRejectPolicy;
import io.github.atengk.boot.workflow.enums.AndSignThresholdType;
import io.github.atengk.boot.workflow.enums.AssigneeType;
import io.github.atengk.boot.workflow.enums.ConditionLogic;
import io.github.atengk.boot.workflow.enums.ConditionOperator;
import io.github.atengk.boot.workflow.enums.EmptyAssigneePolicy;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.enums.FieldPermissionMode;
import io.github.atengk.boot.workflow.enums.ParallelGatewayRole;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.SignType;
import io.github.atengk.boot.workflow.enums.WithdrawPolicy;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.model.graph.AndSignConfig;
import io.github.atengk.boot.workflow.model.graph.AssigneeConfig;
import io.github.atengk.boot.workflow.model.graph.ConditionGroup;
import io.github.atengk.boot.workflow.model.graph.ConditionRule;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import io.github.atengk.boot.workflow.model.graph.WorkflowEdge;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.solid.ext.workflow.api.enums.WorkflowCategoryEnum;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.handler.AmountRiskTagServiceTaskHandler;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置只读示范流程预设模板库。
 * <p>
 * 提供 2 套 100% 通过规范强校验的标准示范模板（通用请假审批 {@code preset_leave_apply} 与
 * 费用报销审批 {@code preset_expense_claim}），完整包含节点画布坐标与连线 {@code pointsList}，
 * 供前端设计器与 VBen 管理端按需初始化草稿（不通过 Flyway 向业务表写入示范数据）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class WorkflowPresetLibrary {

    /**
     * 预设 1：通用请假审批模板标识
     */
    public static final String PRESET_LEAVE_APPLY = "preset_leave_apply";

    /**
     * 预设 2：费用报销审批模板标识
     */
    public static final String PRESET_EXPENSE_CLAIM = "preset_expense_claim";

    /**
     * 返回全部内置只读预设示范模板列表（按防篡改深拷贝返回）。
     *
     * @return 预设示范模板列表
     */
    public List<WorkflowPresetDefinition> listPresets() {
        return List.of(buildLeaveApplyPreset(), buildExpenseClaimPreset());
    }

    /**
     * 按预设标识获取只读预设模板详情，不存在时抛出 {@code 120020}。
     *
     * @param presetKey 预设模板唯一标识
     * @return 预设示范模板详情
     */
    public WorkflowPresetDefinition getPreset(String presetKey) {
        if (!StringUtils.hasText(presetKey)) {
            throw new BusinessException(ExtWorkflowResultCode.PRESET_NOT_FOUND, "预设模板标识不能为空");
        }
        String trimmed = presetKey.trim();
        if (PRESET_LEAVE_APPLY.equals(trimmed)) {
            return buildLeaveApplyPreset();
        }
        if (PRESET_EXPENSE_CLAIM.equals(trimmed)) {
            return buildExpenseClaimPreset();
        }
        throw new BusinessException(ExtWorkflowResultCode.PRESET_NOT_FOUND, "未找到预设模板: " + trimmed);
    }

    private WorkflowPresetDefinition buildLeaveApplyPreset() {
        WorkflowNode start = WorkflowNode.builder()
                .nodeId("start")
                .nodeName("发起申请")
                .nodeType(WorkflowNodeType.START)
                .properties(nodeCoords(120, 220, 120, 60, Map.of("starterScopeType", "ALL")))
                .build();

        WorkflowNode deptApprove = WorkflowNode.builder()
                .nodeId("dept_approve")
                .nodeName("直属主管审批")
                .nodeType(WorkflowNodeType.USER_TASK)
                .signType(SignType.SINGLE)
                .assigneeConfig(AssigneeConfig.builder()
                        .type(AssigneeType.DEPT_LEADER)
                        .params(Map.of("skipSelf", true, "skipEmptyUpward", true))
                        .build())
                .emptyAssigneePolicy(EmptyAssigneePolicy.FAIL_FAST)
                .properties(nodeCoords(320, 220, 160, 72, Map.of(
                        "allowReject", true,
                        "allowReturn", true,
                        "returnScope", "START",
                        "allowTransfer", true,
                        "allowCc", true
                )))
                .build();

        WorkflowNode daysGateway = WorkflowNode.builder()
                .nodeId("days_gateway")
                .nodeName("请假天数判定")
                .nodeType(WorkflowNodeType.EXCLUSIVE_GATEWAY)
                .properties(nodeCoords(560, 220, 120, 72, Map.of()))
                .build();

        WorkflowNode directorApprove = WorkflowNode.builder()
                .nodeId("director_approve")
                .nodeName("隔级主管复核")
                .nodeType(WorkflowNodeType.USER_TASK)
                .signType(SignType.SINGLE)
                .assigneeConfig(AssigneeConfig.builder()
                        .type(AssigneeType.REPORT_LINE)
                        .level(2)
                        .params(Map.of("skipSelf", true, "skipEmptyUpward", true, "mode", "NTH"))
                        .build())
                .emptyAssigneePolicy(EmptyAssigneePolicy.FAIL_FAST)
                .properties(nodeCoords(760, 130, 160, 72, Map.of(
                        "allowReject", true,
                        "allowReturn", true,
                        "returnScope", "ANY_PASSED",
                        "allowTransfer", true,
                        "allowCc", true
                )))
                .build();

        WorkflowNode hrCc = WorkflowNode.builder()
                .nodeId("hr_cc")
                .nodeName("组织汇报线备案抄送")
                .nodeType(WorkflowNodeType.CC_TASK)
                .assigneeConfig(AssigneeConfig.builder()
                        .type(AssigneeType.STARTER)
                        .build())
                .properties(nodeCoords(990, 130, 160, 68, Map.of()))
                .build();

        WorkflowNode endApproved = WorkflowNode.builder()
                .nodeId("end_approved")
                .nodeName("审批通过")
                .nodeType(WorkflowNodeType.END)
                .endStatus(ProcessInstanceStatus.APPROVED)
                .properties(nodeCoords(1220, 220, 120, 60, Map.of()))
                .build();

        ConditionGroup overThreeDays = ConditionGroup.builder()
                .logic(ConditionLogic.AND)
                .rules(List.of(ConditionRule.builder()
                        .fieldPath("form.days")
                        .operator(ConditionOperator.GT)
                        .value(3)
                        .build()))
                .build();

        ProcessGraph graph = ProcessGraph.builder()
                .nodes(List.of(start, deptApprove, daysGateway, directorApprove, hrCc, endApproved))
                .edges(List.of(
                        edge("e_start_dept", "start", "dept_approve", "提交", 0, false, null,
                                points(point(180, 220), point(240, 220)), point(210, 206)),
                        edge("e_dept_gw", "dept_approve", "days_gateway", "同意", 0, false, null,
                                points(point(400, 220), point(500, 220)), point(450, 206)),
                        edge("e_gw_director", "days_gateway", "director_approve", "超过3天", 1, false, overThreeDays,
                                points(point(560, 184), point(560, 130), point(680, 130)), point(615, 118)),
                        edge("e_director_cc", "director_approve", "hr_cc", "同意", 0, false, null,
                                points(point(840, 130), point(910, 130)), point(875, 118)),
                        edge("e_cc_end", "hr_cc", "end_approved", "自动完成", 0, false, null,
                                points(point(1070, 130), point(1220, 130), point(1220, 190)), point(1145, 118)),
                        edge("e_gw_default", "days_gateway", "end_approved", "3天及以内", 99, true, null,
                                points(point(620, 220), point(1160, 220)), point(890, 206))
                ))
                .build();

        Map<String, Object> formSchema = Map.of(
                "widgets", List.of(
                        widget("select", "leaveType", "请假类型", Map.of(
                                "options", List.of(
                                        Map.of("label", "年假", "value", "ANNUAL"),
                                        Map.of("label", "事假", "value", "PERSONAL"),
                                        Map.of("label", "病假", "value", "SICK")
                                )
                        )),
                        widget("date-range", "dateRange", "请假起止日期", Map.of("valueFormat", "YYYY-MM-DD")),
                        widget("input-number", "days", "请假天数", Map.of("min", 0.5, "step", 0.5)),
                        widget("textarea", "reason", "请假事由", Map.of("rows", 3)),
                        widget("file-upload", "proofFiles", "证明材料附件", Map.of("limit", 5))
                )
        );

        Map<String, Map<String, FieldPermission>> fieldPermissions = new LinkedHashMap<>();
        fieldPermissions.put("start", Map.of(
                "leaveType", FieldPermission.REQUIRED,
                "dateRange", FieldPermission.REQUIRED,
                "days", FieldPermission.REQUIRED,
                "reason", FieldPermission.REQUIRED,
                "proofFiles", FieldPermission.EDITABLE
        ));
        fieldPermissions.put("dept_approve", Map.of(
                "leaveType", FieldPermission.READONLY,
                "dateRange", FieldPermission.READONLY,
                "days", FieldPermission.READONLY,
                "reason", FieldPermission.READONLY,
                "proofFiles", FieldPermission.READONLY
        ));
        fieldPermissions.put("director_approve", Map.of(
                "leaveType", FieldPermission.READONLY,
                "dateRange", FieldPermission.READONLY,
                "days", FieldPermission.READONLY,
                "reason", FieldPermission.READONLY,
                "proofFiles", FieldPermission.HIDDEN
        ));

        ProcessPolicy policy = ProcessPolicy.builder()
                .withdrawPolicy(WithdrawPolicy.BEFORE_FIRST_APPROVAL)
                .preventDuplicateActiveBusinessKey(Boolean.FALSE)
                .fieldPermissionMode(FieldPermissionMode.REJECT)
                .build();

        return new WorkflowPresetDefinition(
                PRESET_LEAVE_APPLY,
                "leave_apply",
                "通用请假审批",
                WorkflowCategoryEnum.HR.getCode(),
                "覆盖部门负责人自本人跳过上溯、排他条件网关、二级汇报线与发起人备案抄送",
                JsonUtil.deepClone(graph),
                JsonUtil.deepClone(formSchema),
                JsonUtil.deepClone(fieldPermissions),
                JsonUtil.deepClone(policy)
        );
    }

    private WorkflowPresetDefinition buildExpenseClaimPreset() {
        WorkflowNode start = WorkflowNode.builder()
                .nodeId("start")
                .nodeName("报销申请提交")
                .nodeType(WorkflowNodeType.START)
                .properties(nodeCoords(100, 240, 120, 60, Map.of("starterScopeType", "ALL")))
                .build();

        WorkflowNode riskTag = WorkflowNode.builder()
                .nodeId("risk_tag")
                .nodeName("金额风控自动打标")
                .nodeType(WorkflowNodeType.SERVICE_TASK)
                .handlerKey(AmountRiskTagServiceTaskHandler.HANDLER_KEY)
                .properties(nodeCoords(280, 240, 160, 68, Map.of(
                        "amountField", "amount",
                        "threshold", 5000
                )))
                .build();

        WorkflowNode riskGateway = WorkflowNode.builder()
                .nodeId("risk_gateway")
                .nodeName("风险等级分支")
                .nodeType(WorkflowNodeType.EXCLUSIVE_GATEWAY)
                .properties(nodeCoords(490, 240, 120, 72, Map.of()))
                .build();

        WorkflowNode forkReview = WorkflowNode.builder()
                .nodeId("fork_review")
                .nodeName("高额并发分叉")
                .nodeType(WorkflowNodeType.PARALLEL_GATEWAY)
                .gatewayRole(ParallelGatewayRole.FORK)
                .properties(nodeCoords(660, 150, 120, 72, Map.of()))
                .build();

        WorkflowNode financeSign = WorkflowNode.builder()
                .nodeId("finance_sign")
                .nodeName("财务会签复核")
                .nodeType(WorkflowNodeType.USER_TASK)
                .signType(SignType.AND_SIGN)
                .andSignConfig(AndSignConfig.builder()
                        .thresholdType(AndSignThresholdType.ALL)
                        .rejectPolicy(AndSignRejectPolicy.IMPOSSIBLE_TO_PASS)
                        .build())
                .assigneeConfig(AssigneeConfig.builder()
                        .type(AssigneeType.DEPT_LEADER)
                        .params(Map.of("skipSelf", true, "skipEmptyUpward", true))
                        .build())
                .emptyAssigneePolicy(EmptyAssigneePolicy.FAIL_FAST)
                .properties(nodeCoords(860, 80, 160, 72, Map.of(
                        "allowReject", true,
                        "allowReturn", true,
                        "returnScope", "START",
                        "allowTransfer", true,
                        "allowCc", true
                )))
                .build();

        WorkflowNode legalSign = WorkflowNode.builder()
                .nodeId("legal_sign")
                .nodeName("法务合规会签")
                .nodeType(WorkflowNodeType.USER_TASK)
                .signType(SignType.OR_SIGN)
                .assigneeConfig(AssigneeConfig.builder()
                        .type(AssigneeType.REPORT_LINE)
                        .level(2)
                        .params(Map.of("skipSelf", true, "skipEmptyUpward", true, "mode", "NTH"))
                        .build())
                .emptyAssigneePolicy(EmptyAssigneePolicy.FAIL_FAST)
                .properties(nodeCoords(860, 210, 160, 72, Map.of(
                        "allowReject", true,
                        "allowReturn", true,
                        "returnScope", "PREVIOUS",
                        "allowTransfer", true,
                        "allowCc", true
                )))
                .build();

        WorkflowNode joinReview = WorkflowNode.builder()
                .nodeId("join_review")
                .nodeName("风控汇聚网关")
                .nodeType(WorkflowNodeType.PARALLEL_GATEWAY)
                .gatewayRole(ParallelGatewayRole.JOIN)
                .properties(nodeCoords(1070, 150, 120, 72, Map.of()))
                .build();

        WorkflowNode deptNormal = WorkflowNode.builder()
                .nodeId("dept_normal")
                .nodeName("常规部门审批")
                .nodeType(WorkflowNodeType.USER_TASK)
                .signType(SignType.SINGLE)
                .assigneeConfig(AssigneeConfig.builder()
                        .type(AssigneeType.DEPT_LEADER)
                        .params(Map.of("skipSelf", true, "skipEmptyUpward", true))
                        .build())
                .emptyAssigneePolicy(EmptyAssigneePolicy.FAIL_FAST)
                .properties(nodeCoords(760, 340, 160, 72, Map.of(
                        "allowReject", true,
                        "allowReturn", true,
                        "returnScope", "ANY_PASSED",
                        "allowTransfer", true,
                        "allowCc", true
                )))
                .build();

        WorkflowNode endApproved = WorkflowNode.builder()
                .nodeId("end_approved")
                .nodeName("财务归档完成")
                .nodeType(WorkflowNodeType.END)
                .endStatus(ProcessInstanceStatus.APPROVED)
                .properties(nodeCoords(1250, 240, 120, 60, Map.of()))
                .build();

        ConditionGroup highRiskCond = ConditionGroup.builder()
                .logic(ConditionLogic.AND)
                .rules(List.of(ConditionRule.builder()
                        .fieldPath("vars.riskLevel")
                        .operator(ConditionOperator.EQ)
                        .value("HIGH")
                        .build()))
                .build();

        ProcessGraph graph = ProcessGraph.builder()
                .nodes(List.of(start, riskTag, riskGateway, forkReview, financeSign, legalSign, joinReview, deptNormal, endApproved))
                .edges(List.of(
                        edge("e_start_risk", "start", "risk_tag", "提交打标", 0, false, null,
                                points(point(160, 240), point(200, 240)), point(180, 226)),
                        edge("e_risk_gw", "risk_tag", "risk_gateway", "计算完成", 0, false, null,
                                points(point(360, 240), point(430, 240)), point(395, 226)),
                        edge("e_gw_high", "risk_gateway", "fork_review", "高额风控", 1, false, highRiskCond,
                                points(point(490, 204), point(490, 150), point(600, 150)), point(545, 138)),
                        edge("e_fork_fin", "fork_review", "finance_sign", "财务分支", 0, false, null,
                                points(point(660, 114), point(660, 80), point(780, 80)), point(720, 68)),
                        edge("e_fork_leg", "fork_review", "legal_sign", "法务分支", 0, false, null,
                                points(point(660, 186), point(660, 210), point(780, 210)), point(720, 198)),
                        edge("e_fin_join", "finance_sign", "join_review", "汇入", 0, false, null,
                                points(point(940, 80), point(1070, 80), point(1070, 114)), point(1005, 68)),
                        edge("e_leg_join", "legal_sign", "join_review", "汇入", 0, false, null,
                                points(point(940, 210), point(1070, 210), point(1070, 186)), point(1005, 198)),
                        edge("e_join_end", "join_review", "end_approved", "通过", 0, false, null,
                                points(point(1130, 150), point(1250, 150), point(1250, 210)), point(1190, 138)),
                        edge("e_gw_normal", "risk_gateway", "dept_normal", "常规金额", 99, true, null,
                                points(point(490, 276), point(490, 340), point(680, 340)), point(585, 328)),
                        edge("e_normal_end", "dept_normal", "end_approved", "通过", 0, false, null,
                                points(point(840, 340), point(1250, 340), point(1250, 270)), point(1045, 328))
                ))
                .build();

        Map<String, Object> itemsSubform = new LinkedHashMap<>();
        itemsSubform.put("type", "subform");
        itemsSubform.put("modelKey", "items");
        itemsSubform.put("label", "费用明细");
        itemsSubform.put("children", List.of(
                widget("dict-select", "category", "费用科目", Map.of("dictCode", "ext_wf_expense_category")),
                widget("input-number", "itemAmount", "明细金额", Map.of("min", 0.01, "precision", 2)),
                widget("input", "note", "费用说明", Map.of("maxlength", 200))
        ));

        Map<String, Object> formSchema = Map.of(
                "widgets", List.of(
                        widget("input", "subject", "报销事由", Map.of("maxlength", 120)),
                        widget("input-number", "amount", "报销总金额", Map.of("min", 0.01, "precision", 2)),
                        itemsSubform,
                        widget("file-upload", "invoices", "电子发票附件", Map.of("limit", 10))
                )
        );

        Map<String, FieldPermission> startPerms = new LinkedHashMap<>();
        startPerms.put("subject", FieldPermission.REQUIRED);
        startPerms.put("amount", FieldPermission.REQUIRED);
        startPerms.put("items", FieldPermission.EDITABLE);
        startPerms.put("items.category", FieldPermission.REQUIRED);
        startPerms.put("items.itemAmount", FieldPermission.REQUIRED);
        startPerms.put("items.note", FieldPermission.EDITABLE);
        startPerms.put("invoices", FieldPermission.EDITABLE);

        Map<String, FieldPermission> legalPerms = new LinkedHashMap<>();
        legalPerms.put("subject", FieldPermission.READONLY);
        legalPerms.put("amount", FieldPermission.HIDDEN);
        legalPerms.put("items", FieldPermission.READONLY);
        legalPerms.put("items.category", FieldPermission.READONLY);
        legalPerms.put("items.itemAmount", FieldPermission.HIDDEN);
        legalPerms.put("items.note", FieldPermission.READONLY);
        legalPerms.put("invoices", FieldPermission.READONLY);

        Map<String, FieldPermission> financePerms = new LinkedHashMap<>();
        financePerms.put("subject", FieldPermission.READONLY);
        financePerms.put("amount", FieldPermission.READONLY);
        financePerms.put("items", FieldPermission.READONLY);
        financePerms.put("items.category", FieldPermission.READONLY);
        financePerms.put("items.itemAmount", FieldPermission.READONLY);
        financePerms.put("items.note", FieldPermission.READONLY);
        financePerms.put("invoices", FieldPermission.READONLY);

        Map<String, Map<String, FieldPermission>> fieldPermissions = new LinkedHashMap<>();
        fieldPermissions.put("start", startPerms);
        fieldPermissions.put("finance_sign", financePerms);
        fieldPermissions.put("legal_sign", legalPerms);
        fieldPermissions.put("dept_normal", financePerms);

        ProcessPolicy policy = ProcessPolicy.builder()
                .withdrawPolicy(WithdrawPolicy.BEFORE_FIRST_APPROVAL)
                .preventDuplicateActiveBusinessKey(Boolean.FALSE)
                .fieldPermissionMode(FieldPermissionMode.REJECT)
                .build();

        return new WorkflowPresetDefinition(
                PRESET_EXPENSE_CLAIM,
                "expense_claim",
                "费用报销审批",
                WorkflowCategoryEnum.FINANCE.getCode(),
                "覆盖子表明细与二级列权限控制、内置风控 SERVICE_TASK 自动打标及高额 Fork-Join 并行分支",
                JsonUtil.deepClone(graph),
                JsonUtil.deepClone(formSchema),
                JsonUtil.deepClone(fieldPermissions),
                JsonUtil.deepClone(policy)
        );
    }

    private static Map<String, Object> nodeCoords(
            int x,
            int y,
            int width,
            int height,
            Map<String, Object> extras
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("x", x);
        map.put("y", y);
        map.put("width", width);
        map.put("height", height);
        if (extras != null) {
            map.putAll(extras);
        }
        return map;
    }

    private static WorkflowEdge edge(
            String edgeId,
            String source,
            String target,
            String name,
            int priority,
            boolean defaultEdge,
            ConditionGroup conditionGroup,
            List<Map<String, Object>> pointsList,
            Map<String, Object> textPos
    ) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("pointsList", pointsList);
        props.put("text", textPos);
        return WorkflowEdge.builder()
                .edgeId(edgeId)
                .sourceNodeId(source)
                .targetNodeId(target)
                .edgeName(name)
                .priority(priority)
                .defaultEdge(defaultEdge)
                .conditionGroup(conditionGroup)
                .properties(props)
                .build();
    }

    @SafeVarargs
    private static List<Map<String, Object>> points(Map<String, Object>... pts) {
        return List.of(pts);
    }

    private static Map<String, Object> point(int x, int y) {
        return Map.of("x", x, "y", y);
    }

    private static Map<String, Object> widget(
            String type,
            String modelKey,
            String label,
            Map<String, Object> props
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", type);
        map.put("modelKey", modelKey);
        map.put("label", label);
        map.put("props", props != null ? props : Map.of());
        return map;
    }
}
