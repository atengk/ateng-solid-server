package io.github.atengk.solid.ext.workflow.validator;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.workflow.enums.AssigneeType;
import io.github.atengk.boot.workflow.enums.ConditionLogic;
import io.github.atengk.boot.workflow.enums.ConditionOperator;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.SignType;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.model.graph.AssigneeConfig;
import io.github.atengk.boot.workflow.model.graph.ConditionGroup;
import io.github.atengk.boot.workflow.model.graph.ConditionRule;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import io.github.atengk.boot.workflow.model.graph.WorkflowEdge;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.properties.WorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.handler.AmountRiskTagServiceTaskHandler;
import io.github.atengk.solid.ext.workflow.preset.WorkflowPresetDefinition;
import io.github.atengk.solid.ext.workflow.preset.WorkflowPresetLibrary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link WorkflowDefinitionValidator} 与 {@link WorkflowPresetLibrary} 全量规范强校验与预设模板测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class WorkflowDefinitionValidatorAndPresetTest {

    private final WorkflowDefinitionValidator validator = createValidator(new SolidExtWorkflowProperties(), false);
    private final WorkflowPresetLibrary presetLibrary = new WorkflowPresetLibrary();

    private static WorkflowDefinitionValidator createValidator(
            SolidExtWorkflowProperties extProps,
            boolean spelEnabled
    ) {
        WorkflowProperties wfProps = new WorkflowProperties();
        wfProps.getCondition().setSpelEnabled(spelEnabled);
        return new WorkflowDefinitionValidator(
                extProps,
                wfProps,
                new ObjectMapper(),
                List.of(new AmountRiskTagServiceTaskHandler())
        );
    }

    @Test
    @DisplayName("内置两套预设模板应 100% 通过发布强校验且完整包含坐标与折线拐点")
    void shouldValidateBuiltInPresetsSuccessfully() {
        List<WorkflowPresetDefinition> presets = presetLibrary.listPresets();
        assertThat(presets).hasSize(2);

        for (WorkflowPresetDefinition preset : presets) {
            WorkflowDefinitionValidationResult result = validator.validate(
                    preset.graph(), preset.formSchema(), preset.fieldPermissions(), preset.policy());
            assertThat(result.valid())
                    .as("预设模板 [%s] 校验应当通过: %s", preset.presetKey(), result.issues())
                    .isTrue();
            assertThat(preset.graph().getNodes())
                    .allSatisfy(node -> assertThat(node.getProperties()).containsKeys("x", "y", "width", "height"));
            assertThat(preset.graph().getEdges())
                    .allSatisfy(edge -> assertThat(edge.getProperties()).containsKey("pointsList"));
        }

        assertThatThrownBy(() -> presetLibrary.getPreset("not_exists"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.PRESET_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("14+3 规范表单白名单合法控件全量通过，越界控件、超深子表、重复键与脚本回调均阻断 120006")
    void shouldEnforceCanonicalFormWhitelistAndSecurityRules() {
        ProcessGraph graph = simpleLinearGraph(AssigneeConfig.builder()
                .type(AssigneeType.DEPT_LEADER)
                .build());

        List<Map<String, Object>> validWidgets = new ArrayList<>();
        for (String leafType : WorkflowDefinitionValidator.ALLOWED_LEAF_WIDGET_TYPES) {
            validWidgets.add(Map.of(
                    "type", leafType,
                    "modelKey", "f_" + leafType.replace('-', '_'),
                    "label", leafType
            ));
        }
        validWidgets.add(Map.of(
                "type", "card",
                "label", "布局卡片",
                "children", List.of(Map.of("type", "input", "modelKey", "nestedInCard"))
        ));
        validWidgets.add(Map.of(
                "type", "subform",
                "modelKey", "details",
                "children", List.of(Map.of("type", "input-number", "modelKey", "qty"))
        ));

        Map<String, Object> validSchema = Map.of("widgets", validWidgets);
        assertThatCode(() -> validator.assertValid(graph, validSchema, Map.of(), new ProcessPolicy()))
                .doesNotThrowAnyException();
        assertThat(WorkflowDefinitionValidator.extractFileUploadFieldKeys(validSchema))
                .containsExactly("f_file_upload");

        // 1. 非白名单控件 editor
        assertSchemaRejected(graph, Map.of("widgets", List.of(Map.of("type", "editor", "modelKey", "richContent"))), Map.of());
        // 2. 子表嵌套超过 1 层
        assertSchemaRejected(graph, Map.of("widgets", List.of(Map.of(
                "type", "subform",
                "modelKey", "outer",
                "children", List.of(Map.of(
                        "type", "subform",
                        "modelKey", "inner",
                        "children", List.of(Map.of("type", "input", "modelKey", "leaf"))
                ))
        ))), Map.of());
        // 3. 重复 modelKey
        assertSchemaRejected(graph, Map.of("widgets", List.of(
                Map.of("type", "input", "modelKey", "dupKey"),
                Map.of("type", "textarea", "modelKey", "dupKey")
        )), Map.of());
        // 4. 危险 validator 脚本字段或 <script> 载荷
        assertSchemaRejected(graph, Map.of("widgets", List.of(
                Map.of("type", "input", "modelKey", "safeKey", "props", Map.of("validator", "return true"))
        )), Map.of());
        assertSchemaRejected(graph, Map.of("widgets", List.of(
                Map.of("type", "input", "modelKey", "safeKey", "label", "<script>alert(1)</script>")
        )), Map.of());
        // 5. 字段权限矩阵引用表单中不存在的字段键
        assertSchemaRejected(graph, Map.of("widgets", List.of(
                Map.of("type", "input", "modelKey", "title")
        )), Map.of("approve", Map.of("nonExistentKey", FieldPermission.HIDDEN)));
    }

    @Test
    @DisplayName("超 100 节点 / 超 512KB、未注册 SERVICE_TASK 与禁用 SpEL 时均应按规范错误码阻断")
    void shouldRejectOversizedUnregisteredServiceAndSpelWhenDisabled() {
        // 1. 节点数超上限 -> 120005
        SolidExtWorkflowProperties smallLimits = new SolidExtWorkflowProperties();
        smallLimits.setMaxNodesPerGraph(2);
        WorkflowDefinitionValidator smallNodeValidator = createValidator(smallLimits, false);
        ProcessGraph threeNodesGraph = simpleLinearGraph(AssigneeConfig.builder().type(AssigneeType.STARTER).build());
        assertThatThrownBy(() -> smallNodeValidator.assertValid(threeNodesGraph, Map.of(), Map.of(), new ProcessPolicy()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.DEFINITION_LIMIT_EXCEEDED.getCode());

        // 2. JSON 体积超上限 -> 120005
        SolidExtWorkflowProperties byteLimitProps = new SolidExtWorkflowProperties();
        byteLimitProps.setMaxDefinitionJsonBytes(4096);
        WorkflowDefinitionValidator smallByteValidator = createValidator(byteLimitProps, false);
        String bigDesc = "A".repeat(5000);
        assertThatThrownBy(() -> smallByteValidator.assertValid(
                threeNodesGraph,
                Map.of("widgets", List.of(Map.of("type", "input", "modelKey", "memo", "label", bigDesc))),
                Map.of(),
                new ProcessPolicy()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.DEFINITION_LIMIT_EXCEEDED.getCode());

        // 3. 未注册 SERVICE_TASK handlerKey -> 120011
        ProcessGraph badServiceGraph = ProcessGraph.builder()
                .nodes(List.of(
                        WorkflowNode.builder().nodeId("start").nodeType(WorkflowNodeType.START).build(),
                        WorkflowNode.builder().nodeId("svc").nodeType(WorkflowNodeType.SERVICE_TASK)
                                .handlerKey("unknown_service_handler").build(),
                        WorkflowNode.builder().nodeId("end").nodeType(WorkflowNodeType.END)
                                .endStatus(ProcessInstanceStatus.APPROVED).build()
                ))
                .edges(List.of(
                        WorkflowEdge.builder().edgeId("e1").sourceNodeId("start").targetNodeId("svc").build(),
                        WorkflowEdge.builder().edgeId("e2").sourceNodeId("svc").targetNodeId("end").build()
                ))
                .build();
        assertThatThrownBy(() -> validator.assertValid(badServiceGraph, Map.of(), Map.of(), new ProcessPolicy()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.SERVICE_HANDLER_NOT_REGISTERED.getCode());

        // 4. 全局未启用 SpEL 时发布含 spelExpression 的排他网关连线 -> 120012
        ProcessGraph spelGraph = ProcessGraph.builder()
                .nodes(List.of(
                        WorkflowNode.builder().nodeId("start").nodeType(WorkflowNodeType.START).build(),
                        WorkflowNode.builder().nodeId("gw").nodeType(WorkflowNodeType.EXCLUSIVE_GATEWAY).build(),
                        WorkflowNode.builder().nodeId("u1").nodeType(WorkflowNodeType.USER_TASK)
                                .signType(SignType.SINGLE)
                                .assigneeConfig(AssigneeConfig.builder().type(AssigneeType.STARTER).build()).build(),
                        WorkflowNode.builder().nodeId("end").nodeType(WorkflowNodeType.END)
                                .endStatus(ProcessInstanceStatus.APPROVED).build()
                ))
                .edges(List.of(
                        WorkflowEdge.builder().edgeId("e1").sourceNodeId("start").targetNodeId("gw").build(),
                        WorkflowEdge.builder().edgeId("e2").sourceNodeId("gw").targetNodeId("u1")
                                .priority(1).defaultEdge(false)
                                .conditionGroup(ConditionGroup.builder().logic(ConditionLogic.AND).rules(List.of(
                                        ConditionRule.builder().fieldPath("form.days").operator(ConditionOperator.GT).value(1).build()
                                )).build())
                                .spelExpression("#form['days'] > 1")
                                .build(),
                        WorkflowEdge.builder().edgeId("e3").sourceNodeId("gw").targetNodeId("end")
                                .priority(99).defaultEdge(true).build(),
                        WorkflowEdge.builder().edgeId("e4").sourceNodeId("u1").targetNodeId("end").build()
                ))
                .build();
        assertThatThrownBy(() -> validator.assertValid(spelGraph, Map.of(), Map.of(), new ProcessPolicy()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.SPEL_CONDITION_FORBIDDEN.getCode());
    }

    private void assertSchemaRejected(
            ProcessGraph graph,
            Map<String, Object> schema,
            Map<String, Map<String, FieldPermission>> perms
    ) {
        assertThatThrownBy(() -> validator.assertValid(graph, schema, perms, new ProcessPolicy()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtWorkflowResultCode.FORM_SCHEMA_INVALID.getCode());
    }

    private static ProcessGraph simpleLinearGraph(AssigneeConfig assigneeConfig) {
        return ProcessGraph.builder()
                .nodes(List.of(
                        WorkflowNode.builder().nodeId("start").nodeName("发起").nodeType(WorkflowNodeType.START).build(),
                        WorkflowNode.builder().nodeId("approve").nodeName("审批").nodeType(WorkflowNodeType.USER_TASK)
                                .signType(SignType.SINGLE).assigneeConfig(assigneeConfig).build(),
                        WorkflowNode.builder().nodeId("end").nodeName("结束").nodeType(WorkflowNodeType.END)
                                .endStatus(ProcessInstanceStatus.APPROVED).build()
                ))
                .edges(List.of(
                        WorkflowEdge.builder().edgeId("e1").sourceNodeId("start").targetNodeId("approve").build(),
                        WorkflowEdge.builder().edgeId("e2").sourceNodeId("approve").targetNodeId("end").build()
                ))
                .build();
    }
}
