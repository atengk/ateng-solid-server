package io.github.atengk.solid.ext.workflow.validator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.workflow.core.ProcessGraphValidator;
import io.github.atengk.boot.workflow.enums.AssigneeType;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.enums.WorkflowNodeType;
import io.github.atengk.boot.workflow.model.graph.AssigneeConfig;
import io.github.atengk.boot.workflow.model.graph.GraphValidationIssue;
import io.github.atengk.boot.workflow.model.graph.GraphValidationResult;
import io.github.atengk.boot.workflow.model.graph.ProcessGraph;
import io.github.atengk.boot.workflow.model.graph.ProcessPolicy;
import io.github.atengk.boot.workflow.model.graph.WorkflowEdge;
import io.github.atengk.boot.workflow.model.graph.WorkflowNode;
import io.github.atengk.boot.workflow.properties.WorkflowProperties;
import io.github.atengk.boot.workflow.spi.WorkflowServiceTaskHandler;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 流程定义发布期与干跑全量强校验器。
 * <p>
 * 在底座 {@link ProcessGraphValidator} 拓扑校验之外，叠加实施：
 * 1) 节点上限与 512KB JSON 体积守卫（{@code 120005}）；
 * 2) 双端同源 14+3 规范表单白名单、子表嵌套深度 {@code <= 1}、唯一 {@code modelKey} 与防脚本注入守卫（{@code 120006}）；
 * 3) 字段权限矩阵对节点与表单键的存在性核验（{@code 120006}）；
 * 4) {@code SERVICE_TASK.handlerKey} 服务端白名单核验（{@code 120011}）；
 * 5) 静态选人配置格式及汇报线深度限制（{@code 120006} / {@code 120023}）；
 * 6) 全局关闭 SpEL 时对 {@code edge.spelExpression} 的发布期硬阻断（{@code 120012}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class WorkflowDefinitionValidator {

    /**
     * 双端同源 14 类规范叶子控件白名单
     */
    public static final Set<String> ALLOWED_LEAF_WIDGET_TYPES = Set.of(
            "input",
            "textarea",
            "input-number",
            "select",
            "radio",
            "checkbox",
            "switch",
            "date-picker",
            "date-range",
            "time-picker",
            "dict-select",
            "user-picker",
            "dept-picker",
            "file-upload"
    );

    /**
     * 双端同源 3 类规范容器控件白名单
     */
    public static final Set<String> ALLOWED_CONTAINER_WIDGET_TYPES = Set.of(
            "grid",
            "card",
            "subform"
    );

    private static final Pattern MODEL_KEY_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Pattern DANGEROUS_EVENT_ATTR_PATTERN = Pattern.compile("^on[A-Z].*");
    private static final Set<String> FORBIDDEN_SCRIPT_KEYS = Set.of(
            "validator",
            "asyncvalidator",
            "script",
            "jscode",
            "html",
            "innerhtml",
            "dangerouslysetinnerhtml"
    );

    private final SolidExtWorkflowProperties extProperties;
    private final WorkflowProperties workflowProperties;
    private final ObjectMapper objectMapper;
    private final ProcessGraphValidator graphValidator = new ProcessGraphValidator();
    private final Map<String, WorkflowServiceTaskHandler> registeredHandlers;

    /**
     * 使用容器 Provider 构造强校验器（自动索引所有受管 {@link WorkflowServiceTaskHandler}）。
     *
     * @param extProperties      扩展属性
     * @param workflowProperties 底座引擎属性
     * @param objectMapper       JSON 序列化器
     * @param handlersProvider   服务节点处理器提供器
     */
    public WorkflowDefinitionValidator(
            SolidExtWorkflowProperties extProperties,
            WorkflowProperties workflowProperties,
            ObjectMapper objectMapper,
            ObjectProvider<WorkflowServiceTaskHandler> handlersProvider
    ) {
        this(
                extProperties,
                workflowProperties,
                objectMapper,
                handlersProvider != null ? handlersProvider.orderedStream().toList() : Collections.emptyList()
        );
    }

    /**
     * 使用显式处理器列表构造强校验器（便于离线测试）。
     *
     * @param extProperties      扩展属性
     * @param workflowProperties 底座引擎属性
     * @param objectMapper       JSON 序列化器
     * @param handlers           服务节点处理器列表
     */
    public WorkflowDefinitionValidator(
            SolidExtWorkflowProperties extProperties,
            WorkflowProperties workflowProperties,
            ObjectMapper objectMapper,
            List<WorkflowServiceTaskHandler> handlers
    ) {
        this.extProperties = extProperties != null ? extProperties : new SolidExtWorkflowProperties();
        this.workflowProperties = workflowProperties != null ? workflowProperties : new WorkflowProperties();
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.registeredHandlers = indexHandlers(handlers);
    }

    /**
     * 对流程图、规范表单 Schema、字段权限矩阵与全局策略执行非破坏性全量强校验。
     *
     * @param graph            流程图模型
     * @param formSchema       表单 Schema 定义
     * @param fieldPermissions 节点字段权限矩阵
     * @param policy           全局流程策略
     * @return 结构化校验结果
     */
    public WorkflowDefinitionValidationResult validate(
            ProcessGraph graph,
            Map<String, Object> formSchema,
            Map<String, Map<String, FieldPermission>> fieldPermissions,
            ProcessPolicy policy
    ) {
        List<WorkflowDefinitionValidationIssue> issues = new ArrayList<>();

        // 1. 节点数上限与 JSON 体积上限检查
        validateSizeLimits(graph, formSchema, fieldPermissions, policy, issues);

        // 2. 底座流程图拓扑、连通性、无环 DAG 与 Fork-Join 配对检验
        Set<String> validNodeIds = new HashSet<>();
        if (graph == null || CollectionUtils.isEmpty(graph.getNodes())) {
            issues.add(new WorkflowDefinitionValidationIssue(
                    ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "graph.nodes", "流程图节点列表不能为空"));
        } else {
            GraphValidationResult graphResult = graphValidator.validate(graph);
            if (!graphResult.isValid()) {
                for (GraphValidationIssue gIssue : graphResult.getIssues()) {
                    String path = StringUtils.hasText(gIssue.getNodeId())
                            ? gIssue.getNodeId()
                            : (StringUtils.hasText(gIssue.getEdgeId()) ? gIssue.getEdgeId() : "graph");
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, path, gIssue.getMessage()));
                }
            }
            for (WorkflowNode node : graph.getNodes()) {
                if (node != null && StringUtils.hasText(node.getNodeId())) {
                    validNodeIds.add(node.getNodeId().trim());
                }
            }
        }

        // 3. 14+3 规范表单结构校验并收集全部合法字段路径（含 subformKey 与 subformKey.childKey）
        Set<String> validFieldPaths = validateFormSchemaAndCollectPaths(formSchema, issues);

        // 4. 校验节点权限矩阵引用的节点 ID 与字段键是否真实存在
        validateFieldPermissions(fieldPermissions, validNodeIds, validFieldPaths, issues);

        // 5. 校验节点配置一致性（SERVICE_TASK 白名单、静态选人格式、汇报线深度、START 发起范围）
        validateNodeConfigurations(graph, issues);

        // 6. 校验连线 SpEL 禁止策略
        validateEdgesSpelGuard(graph, issues);

        return WorkflowDefinitionValidationResult.of(issues);
    }

    /**
     * 执行全量强校验，存在任意问题时按最核心错误码立刻抛出 {@link BusinessException}。
     *
     * @param graph            流程图模型
     * @param formSchema       表单 Schema 定义
     * @param fieldPermissions 节点字段权限矩阵
     * @param policy           全局流程策略
     */
    public void assertValid(
            ProcessGraph graph,
            Map<String, Object> formSchema,
            Map<String, Map<String, FieldPermission>> fieldPermissions,
            ProcessPolicy policy
    ) {
        WorkflowDefinitionValidationResult result = validate(graph, formSchema, fieldPermissions, policy);
        if (result.valid()) {
            return;
        }
        ExtWorkflowResultCode primaryCode = selectPrimaryResultCode(result.issues());
        String summary = result.issues().stream()
                .map(WorkflowDefinitionValidationIssue::message)
                .distinct()
                .limit(5)
                .collect(Collectors.joining("; "));
        throw new BusinessException(primaryCode, summary);
    }

    /**
     * 从规范 {@code formSchema} 中提取全部 {@code file-upload} 控件对应的表单字段路径（含 {@code subformKey.childKey}）。
     *
     * @param formSchema 表单 Schema 定义
     * @return 去重保序的 {@code file-upload} 字段路径集合
     */
    public static Set<String> extractFileUploadFieldKeys(Map<String, Object> formSchema) {
        if (CollectionUtils.isEmpty(formSchema)) {
            return Collections.emptySet();
        }
        Set<String> keys = new LinkedHashSet<>();
        List<Map<String, Object>> roots = extractWidgetList(formSchema);
        collectFileUploadKeysRecursive(roots, null, keys);
        return keys.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(keys);
    }

    private void validateSizeLimits(
            ProcessGraph graph,
            Map<String, Object> formSchema,
            Map<String, Map<String, FieldPermission>> fieldPermissions,
            ProcessPolicy policy,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        int maxNodes = extProperties.resolveEffectiveMaxNodesPerGraph();
        if (graph != null && graph.getNodes() != null && graph.getNodes().size() > maxNodes) {
            issues.add(new WorkflowDefinitionValidationIssue(
                    ExtWorkflowResultCode.DEFINITION_LIMIT_EXCEEDED,
                    "graph.nodes",
                    "流程图节点数量（" + graph.getNodes().size() + "）超过系统上限（" + maxNodes + "）"
            ));
        }
        Map<String, Object> bundle = new LinkedHashMap<>(4);
        bundle.put("graph", graph);
        bundle.put("formSchema", formSchema);
        bundle.put("fieldPermissions", fieldPermissions);
        bundle.put("policy", policy);
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(bundle);
            int maxBytes = extProperties.resolveEffectiveMaxDefinitionJsonBytes();
            if (bytes.length > maxBytes) {
                issues.add(new WorkflowDefinitionValidationIssue(
                        ExtWorkflowResultCode.DEFINITION_LIMIT_EXCEEDED,
                        "definition",
                        "流程定义 JSON 体积（" + bytes.length + " 字节）超过允许上限（" + maxBytes + " 字节）"
                ));
            }
        } catch (JsonProcessingException ex) {
            issues.add(new WorkflowDefinitionValidationIssue(
                    ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID,
                    "definition",
                    "流程定义序列化失败: " + ex.getOriginalMessage()
            ));
        }
    }

    private Set<String> validateFormSchemaAndCollectPaths(
            Map<String, Object> formSchema,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        if (CollectionUtils.isEmpty(formSchema)) {
            return Collections.emptySet();
        }
        // 顶层联动规则检查（禁止脚本规则与 eval/Function）
        scanForbiddenScripts(formSchema.get("dynamicRules"), "formSchema.dynamicRules", issues);
        scanForbiddenScripts(formSchema.get("rules"), "formSchema.rules", issues);

        List<Map<String, Object>> widgets = extractWidgetList(formSchema);
        if (widgets.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> allFieldPaths = new LinkedHashSet<>();
        validateWidgetListRecursive(widgets, null, 0, allFieldPaths, issues);
        return allFieldPaths;
    }

    private void validateWidgetListRecursive(
            List<Map<String, Object>> widgets,
            String subformKey,
            int subformDepth,
            Set<String> allFieldPaths,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        for (int i = 0; i < widgets.size(); i++) {
            Map<String, Object> widget = widgets.get(i);
            if (widget == null) {
                continue;
            }
            String rawType = readString(widget.get("type"));
            String normalizedType = rawType != null ? rawType.trim().toLowerCase(Locale.ROOT) : null;
            String rawModelKey = resolveWidgetModelKey(widget);
            String pathHint = StringUtils.hasText(rawModelKey)
                    ? (subformKey != null ? subformKey + "." + rawModelKey : rawModelKey)
                    : "widget[" + i + "]";

            // 全控件扫描禁用脚本属性与事件回调
            scanForbiddenScripts(widget, pathHint, issues);

            if (!StringUtils.hasText(normalizedType)
                    || (!ALLOWED_LEAF_WIDGET_TYPES.contains(normalizedType)
                    && !ALLOWED_CONTAINER_WIDGET_TYPES.contains(normalizedType))) {
                issues.add(new WorkflowDefinitionValidationIssue(
                        ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                        pathHint,
                        "存在白名单外或未声明类型的表单控件: " + rawType
                ));
                continue;
            }

            if (ALLOWED_LEAF_WIDGET_TYPES.contains(normalizedType)) {
                if (!StringUtils.hasText(rawModelKey) || !MODEL_KEY_PATTERN.matcher(rawModelKey.trim()).matches()) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                            pathHint,
                            "表单控件必须声明合法且非空的英文 modelKey: " + pathHint
                    ));
                    continue;
                }
                String fullPath = subformKey != null
                        ? subformKey + "." + rawModelKey.trim()
                        : rawModelKey.trim();
                if (!allFieldPaths.add(fullPath)) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                            fullPath,
                            "表单字段路径重复: " + fullPath
                    ));
                }
                continue;
            }

            // 容器控件分支：grid / card / subform
            if ("subform".equals(normalizedType)) {
                if (subformDepth >= 1) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                            pathHint,
                            "明细子表（subform）最大嵌套深度不得超过 1 层"
                    ));
                    continue;
                }
                if (!StringUtils.hasText(rawModelKey) || !MODEL_KEY_PATTERN.matcher(rawModelKey.trim()).matches()) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                            pathHint,
                            "明细子表（subform）必须声明合法的英文 modelKey"
                    ));
                    continue;
                }
                String cleanSubformKey = rawModelKey.trim();
                if (!allFieldPaths.add(cleanSubformKey)) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                            cleanSubformKey,
                            "明细子表字段路径重复: " + cleanSubformKey
                    ));
                }
                List<Map<String, Object>> children = extractContainerChildren(widget);
                validateWidgetListRecursive(children, cleanSubformKey, subformDepth + 1, allFieldPaths, issues);
            } else {
                // grid / card 仅布局容器，内部子控件继承当前层级与 subformKey
                List<Map<String, Object>> children = extractContainerChildren(widget);
                validateWidgetListRecursive(children, subformKey, subformDepth, allFieldPaths, issues);
            }
        }
    }

    private void scanForbiddenScripts(
            Object node,
            String path,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        if (node == null) {
            return;
        }
        if (node instanceof String text) {
            if (containsDangerousScriptText(text)) {
                issues.add(new WorkflowDefinitionValidationIssue(
                        ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                        path,
                        "表单配置检测到禁用脚本表达式或危险 HTML/JS 载荷"
                ));
            }
            return;
        }
        if (node instanceof Collection<?> col) {
            for (Object item : col) {
                scanForbiddenScripts(item, path, issues);
            }
            return;
        }
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                String key = String.valueOf(entry.getKey()).trim();
                String lowerKey = key.toLowerCase(Locale.ROOT);
                // 跳过容器子控件数组，交由递归主逻辑携带正确路径扫描
                if ("children".equals(lowerKey) || "columns".equals(lowerKey)
                        || "widgets".equals(lowerKey) || "fields".equals(lowerKey)) {
                    continue;
                }
                if (FORBIDDEN_SCRIPT_KEYS.contains(lowerKey)
                        || DANGEROUS_EVENT_ATTR_PATTERN.matcher(key).matches()) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                            path + "." + key,
                            "表单属性禁用脚本回调与危险事件字段: " + key
                    ));
                    continue;
                }
                scanForbiddenScripts(entry.getValue(), path + "." + key, issues);
            }
        }
    }

    private void validateFieldPermissions(
            Map<String, Map<String, FieldPermission>> fieldPermissions,
            Set<String> validNodeIds,
            Set<String> validFieldPaths,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        if (CollectionUtils.isEmpty(fieldPermissions)) {
            return;
        }
        for (Map.Entry<String, Map<String, FieldPermission>> nodeEntry : fieldPermissions.entrySet()) {
            String nodeId = nodeEntry.getKey();
            if (!StringUtils.hasText(nodeId) || !validNodeIds.contains(nodeId.trim())) {
                issues.add(new WorkflowDefinitionValidationIssue(
                        ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                        "fieldPermissions." + nodeId,
                        "字段权限矩阵引用了不存在的流程节点: " + nodeId
                ));
                continue;
            }
            Map<String, FieldPermission> perms = nodeEntry.getValue();
            if (CollectionUtils.isEmpty(perms)) {
                continue;
            }
            for (String fieldKey : perms.keySet()) {
                if (!StringUtils.hasText(fieldKey) || !validFieldPaths.contains(fieldKey.trim())) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                            "fieldPermissions." + nodeId + "." + fieldKey,
                            "字段权限矩阵引用了表单 Schema 中不存在的字段: " + fieldKey
                    ));
                }
            }
        }
    }

    private void validateNodeConfigurations(
            ProcessGraph graph,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        if (graph == null || CollectionUtils.isEmpty(graph.getNodes())) {
            return;
        }
        int maxReportDepth = extProperties.resolveEffectiveMaxReportLineDepth();
        for (WorkflowNode node : graph.getNodes()) {
            if (node == null || node.getNodeType() == null) {
                continue;
            }
            String nodeId = node.getNodeId();
            if (node.getNodeType() == WorkflowNodeType.SERVICE_TASK) {
                String handlerKey = WorkflowContextSupport.trimToNull(node.getHandlerKey());
                if (handlerKey == null || !registeredHandlers.containsKey(handlerKey)) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.SERVICE_HANDLER_NOT_REGISTERED,
                            nodeId,
                            "自动服务节点 [" + nodeId + "] 引用的处理器未在服务端白名单注册: " + node.getHandlerKey()
                    ));
                }
            } else if (node.getNodeType() == WorkflowNodeType.START) {
                validateStartNodeScope(node, issues);
            } else if (node.getNodeType() == WorkflowNodeType.USER_TASK
                    || node.getNodeType() == WorkflowNodeType.CC_TASK) {
                validateAssigneeConfig(nodeId, node.getAssigneeConfig(), maxReportDepth, issues);
            }
        }
    }

    private static void validateStartNodeScope(
            WorkflowNode startNode,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        if (CollectionUtils.isEmpty(startNode.getProperties())) {
            return;
        }
        Object rawType = startNode.getProperties().get("starterScopeType");
        if (rawType == null) {
            return;
        }
        String scopeType = String.valueOf(rawType).trim().toUpperCase(Locale.ROOT);
        if (!"ALL".equals(scopeType) && !"DEPT".equals(scopeType) && !"ROLE".equals(scopeType)) {
            issues.add(new WorkflowDefinitionValidationIssue(
                    ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID,
                    startNode.getNodeId(),
                    "START 节点 starterScopeType 仅允许 ALL / DEPT / ROLE"
            ));
            return;
        }
        if ("DEPT".equals(scopeType) || "ROLE".equals(scopeType)) {
            validateIdListObject(
                    startNode.getProperties().get("starterScopeIds"),
                    startNode.getNodeId() + ".starterScopeIds",
                    "发起范围标识必须为正整数 ID",
                    issues
            );
        }
    }

    private static void validateAssigneeConfig(
            String nodeId,
            AssigneeConfig config,
            int maxReportDepth,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        if (config == null || config.getType() == null) {
            return;
        }
        AssigneeType type = config.getType();
        if (type == AssigneeType.USERS || type == AssigneeType.ROLES || type == AssigneeType.DEPT_LEADER) {
            validateStringIdList(config.getValues(), nodeId, "节点 [" + nodeId + "] 静态选人标识必须为正整数 ID", issues);
        } else if (type == AssigneeType.STARTER_SELECT) {
            validateStringIdList(config.getValues(), nodeId, "节点 [" + nodeId + "] 候选池标识必须为正整数 ID", issues);
            if (!CollectionUtils.isEmpty(config.getParams()) && config.getParams().containsKey("candidateIds")) {
                validateIdListObject(
                        config.getParams().get("candidateIds"),
                        nodeId + ".candidateIds",
                        "节点 [" + nodeId + "] 候选池标识必须为正整数 ID",
                        issues
                );
            }
        } else if (type == AssigneeType.REPORT_LINE) {
            if (config.getLevel() != null && (config.getLevel() < 1 || config.getLevel() > maxReportDepth)) {
                issues.add(new WorkflowDefinitionValidationIssue(
                        ExtWorkflowResultCode.REPORT_LINE_DEPTH_EXCEEDED,
                        nodeId,
                        "节点 [" + nodeId + "] 汇报线层级 [" + config.getLevel() + "] 超出上限 [1 ~ " + maxReportDepth + "]"
                ));
            }
        }
    }

    private void validateEdgesSpelGuard(
            ProcessGraph graph,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        boolean spelEnabled = workflowProperties.getCondition() != null
                && workflowProperties.getCondition().isSpelEnabled();
        if (spelEnabled || graph == null || CollectionUtils.isEmpty(graph.getEdges())) {
            return;
        }
        for (WorkflowEdge edge : graph.getEdges()) {
            if (edge != null && StringUtils.hasText(edge.getSpelExpression())) {
                issues.add(new WorkflowDefinitionValidationIssue(
                        ExtWorkflowResultCode.SPEL_CONDITION_FORBIDDEN,
                        edge.getEdgeId(),
                        "全局未启用 SpEL 条件求值，连线 [" + edge.getEdgeId() + "] 禁止配置 spelExpression，请改用结构化条件树 DSL"
                ));
            }
        }
    }

    private static void collectFileUploadKeysRecursive(
            List<Map<String, Object>> widgets,
            String subformKey,
            Set<String> keys
    ) {
        if (CollectionUtils.isEmpty(widgets)) {
            return;
        }
        for (Map<String, Object> widget : widgets) {
            if (widget == null) {
                continue;
            }
            String type = readString(widget.get("type"));
            if (!StringUtils.hasText(type)) {
                continue;
            }
            String normalizedType = type.trim().toLowerCase(Locale.ROOT);
            String modelKey = resolveWidgetModelKey(widget);
            if ("file-upload".equals(normalizedType) && StringUtils.hasText(modelKey)) {
                keys.add(subformKey != null ? subformKey + "." + modelKey.trim() : modelKey.trim());
            } else if ("subform".equals(normalizedType) && StringUtils.hasText(modelKey)) {
                collectFileUploadKeysRecursive(extractContainerChildren(widget), modelKey.trim(), keys);
            } else if ("grid".equals(normalizedType) || "card".equals(normalizedType)) {
                collectFileUploadKeysRecursive(extractContainerChildren(widget), subformKey, keys);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> extractWidgetList(Map<String, Object> container) {
        for (String key : List.of("widgets", "fields", "items", "children")) {
            Object raw = container.get(key);
            if (raw instanceof List<?> list) {
                List<Map<String, Object>> result = new ArrayList<>(list.size());
                for (Object item : list) {
                    if (item instanceof Map<?, ?> map) {
                        result.add((Map<String, Object>) map);
                    }
                }
                return result;
            }
        }
        return Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> extractContainerChildren(Map<String, Object> container) {
        List<Map<String, Object>> direct = extractWidgetList(container);
        if (!direct.isEmpty()) {
            return direct;
        }
        Object columnsRaw = container.get("columns");
        if (columnsRaw instanceof List<?> columns) {
            List<Map<String, Object>> merged = new ArrayList<>();
            for (Object colObj : columns) {
                if (colObj instanceof Map<?, ?> colMap) {
                    merged.addAll(extractWidgetList((Map<String, Object>) colMap));
                }
            }
            return merged;
        }
        return Collections.emptyList();
    }

    private static String resolveWidgetModelKey(Map<String, Object> widget) {
        for (String candidate : List.of("modelKey", "key", "field")) {
            String value = readString(widget.get(candidate));
            if (StringUtils.hasText(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static void validateStringIdList(
            List<String> values,
            String path,
            String message,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        if (CollectionUtils.isEmpty(values)) {
            return;
        }
        for (String item : values) {
            if (WorkflowContextSupport.parsePositiveLong(item) == null) {
                issues.add(new WorkflowDefinitionValidationIssue(
                        ExtWorkflowResultCode.FORM_SCHEMA_INVALID, path, message + ": " + item));
                return;
            }
        }
    }

    private static void validateIdListObject(
            Object raw,
            String path,
            String message,
            List<WorkflowDefinitionValidationIssue> issues
    ) {
        if (raw == null) {
            return;
        }
        if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                if (item == null || WorkflowContextSupport.parsePositiveLong(String.valueOf(item)) == null) {
                    issues.add(new WorkflowDefinitionValidationIssue(
                            ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, path, message + ": " + item));
                    return;
                }
            }
        }
    }

    private static boolean containsDangerousScriptText(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("<script")
                || lower.contains("javascript:")
                || lower.contains("eval(")
                || lower.contains("new function")
                || lower.contains("onerror=")
                || lower.contains("onload=");
    }

    private static String readString(Object obj) {
        return obj != null ? String.valueOf(obj) : null;
    }

    private static Map<String, WorkflowServiceTaskHandler> indexHandlers(List<WorkflowServiceTaskHandler> handlers) {
        if (CollectionUtils.isEmpty(handlers)) {
            return Collections.emptyMap();
        }
        Map<String, WorkflowServiceTaskHandler> map = new HashMap<>();
        for (WorkflowServiceTaskHandler handler : handlers) {
            if (handler != null && StringUtils.hasText(handler.getHandlerKey())) {
                map.put(handler.getHandlerKey().trim(), handler);
            }
        }
        return Collections.unmodifiableMap(map);
    }

    private static ExtWorkflowResultCode selectPrimaryResultCode(List<WorkflowDefinitionValidationIssue> issues) {
        List<ExtWorkflowResultCode> priorityOrder = List.of(
                ExtWorkflowResultCode.DEFINITION_LIMIT_EXCEEDED,
                ExtWorkflowResultCode.SPEL_CONDITION_FORBIDDEN,
                ExtWorkflowResultCode.SERVICE_HANDLER_NOT_REGISTERED,
                ExtWorkflowResultCode.REPORT_LINE_DEPTH_EXCEEDED,
                ExtWorkflowResultCode.FORM_SCHEMA_INVALID,
                ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID
        );
        for (ExtWorkflowResultCode candidate : priorityOrder) {
            for (WorkflowDefinitionValidationIssue issue : issues) {
                if (issue.resultCode() == candidate) {
                    return candidate;
                }
            }
        }
        return issues.get(0).resultCode();
    }
}
