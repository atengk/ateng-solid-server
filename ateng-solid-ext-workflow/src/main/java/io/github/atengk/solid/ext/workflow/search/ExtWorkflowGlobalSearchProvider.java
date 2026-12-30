package io.github.atengk.solid.ext.workflow.search;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.workflow.enums.WorkflowTaskStatus;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.model.domain.WorkflowTask;
import io.github.atengk.boot.workflow.model.request.ProcessInstanceQuery;
import io.github.atengk.boot.workflow.model.request.WorkflowTaskQuery;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.boot.workflow.spi.repository.WorkflowTaskRepository;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.workflow.autoconfigure.ExtWorkflowAutoConfiguration;
import io.github.atengk.solid.ext.workflow.support.WorkflowExecutionContextHolder;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 审批工作流跨扩展全局聚合检索提供者（类别 {@code WORKFLOW}）。
 * <p>
 * 严守三项隔离不变量：强锁定调用人 {@code ownerTenantId}（无视超管跨租户观察态）、复核归属租户套餐门控，
 * 并仅在具备 {@code ext:workflow:approve} 或 {@code ext:workflow:start} 权限时分别检索本人待办与我发起的流程实例，
 * 输出带安全查询串的站内深链。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtWorkflowGlobalSearchProvider implements SolidGlobalSearchProvider {

    private static final String PERM_APPROVE = "ext:workflow:approve";
    private static final String PERM_START = "ext:workflow:start";
    private static final int PROVIDER_ORDER = 20;
    private static final long TODO_SCAN_CAP = 50L;

    private static final Comparator<SolidGlobalSearchHit> UPDATED_AT_DESC =
            Comparator.comparing(
                    SolidGlobalSearchHit::updatedAt,
                    Comparator.nullsLast(Comparator.reverseOrder())
            );

    private final WorkflowTaskRepository taskRepository;
    private final ProcessInstanceRepository instanceRepository;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;

    @Override
    public String getCategory() {
        return SolidGlobalSearchCategories.WORKFLOW;
    }

    @Override
    public int getOrder() {
        return PROVIDER_ORDER;
    }

    @Override
    public boolean isEnabledFor(SolidGlobalSearchContext context) {
        if (context == null || context.ownerTenantId() == null || context.userId() == null) {
            return false;
        }
        if (!context.enabledExtensions().isEmpty()
                && !context.hasExtension(ExtWorkflowAutoConfiguration.EXTENSION_ID)) {
            return false;
        }
        boolean hasPerm = context.hasPermission(PERM_APPROVE) || context.hasPermission(PERM_START);
        if (!hasPerm) {
            return false;
        }
        return isTenantPackageGranted(context.ownerTenantId());
    }

    @Override
    public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
        if (query == null
                || query.ownerTenantId() == null
                || query.userId() == null
                || !StringUtils.hasText(query.keyword())) {
            return Collections.emptyList();
        }
        Long ownerTenantId = query.ownerTenantId();
        if (!isTenantPackageGranted(ownerTenantId)) {
            return Collections.emptyList();
        }
        boolean canApprove = query.hasPermission(PERM_APPROVE);
        boolean canStart = query.hasPermission(PERM_START);
        if (!canApprove && !canStart) {
            return Collections.emptyList();
        }

        String ownerTenantStr = String.valueOf(ownerTenantId);
        String userIdStr = String.valueOf(query.userId());
        String keyword = query.keyword();
        int limit = query.limit();

        List<SolidGlobalSearchHit> hits = TenantContextHolder.runWithTenant(ownerTenantId, () ->
                WorkflowExecutionContextHolder.runWith(ownerTenantId, query.userId(), () -> {
                    List<SolidGlobalSearchHit> collected = new ArrayList<>(limit * 2);
                    if (canApprove) {
                        collected.addAll(searchTodoTasks(ownerTenantStr, userIdStr, keyword, limit));
                    }
                    if (canStart) {
                        collected.addAll(searchStartedInstances(ownerTenantStr, userIdStr, keyword, limit));
                    }
                    return collected;
                })
        );
        if (CollectionUtils.isEmpty(hits)) {
            return Collections.emptyList();
        }
        hits.sort(UPDATED_AT_DESC);
        return hits.size() <= limit ? List.copyOf(hits) : List.copyOf(hits.subList(0, limit));
    }

    private List<SolidGlobalSearchHit> searchTodoTasks(
            String ownerTenantStr,
            String userIdStr,
            String keyword,
            int limit
    ) {
        WorkflowTaskQuery todoQuery = new WorkflowTaskQuery();
        todoQuery.setAssigneeId(userIdStr);
        todoQuery.setStatus(WorkflowTaskStatus.PENDING);
        todoQuery.setCurrent(1L);
        todoQuery.setSize(TODO_SCAN_CAP);

        PageResult<WorkflowTask> page = taskRepository.findTodoPage(ownerTenantStr, todoQuery);
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return Collections.emptyList();
        }
        String lowerKeyword = keyword.toLowerCase(Locale.ROOT);
        Map<Long, ProcessInstance> instanceCache = new HashMap<>();
        List<SolidGlobalSearchHit> hits = new ArrayList<>(limit);
        for (WorkflowTask task : page.getRecords()) {
            if (task == null || task.getId() == null) {
                continue;
            }
            ProcessInstance inst = null;
            if (task.getInstanceId() != null) {
                inst = instanceCache.computeIfAbsent(
                        task.getInstanceId(),
                        id -> instanceRepository.findById(ownerTenantStr, id)
                );
            }
            String title = inst != null && StringUtils.hasText(inst.getTitle())
                    ? inst.getTitle().trim()
                    : (StringUtils.hasText(task.getNodeName()) ? task.getNodeName().trim() : "审批待办 #" + task.getId());
            String processKey = inst != null ? inst.getProcessKey() : null;
            String businessKey = inst != null ? inst.getBusinessKey() : null;
            String nodeName = StringUtils.hasText(task.getNodeName()) ? task.getNodeName().trim() : task.getNodeId();

            if (!containsIgnoreCase(title, lowerKeyword)
                    && !containsIgnoreCase(nodeName, lowerKeyword)
                    && !containsIgnoreCase(processKey, lowerKeyword)
                    && !containsIgnoreCase(businessKey, lowerKeyword)) {
                continue;
            }

            String subtitle = "待我审批" + (StringUtils.hasText(nodeName) ? " · " + nodeName : "");
            String bizUrl = "/ext/workflow/workbench?tab=todo&instanceId=" + task.getInstanceId()
                    + "&taskId=" + task.getId();
            hits.add(new SolidGlobalSearchHit(
                    SolidGlobalSearchCategories.WORKFLOW,
                    "task:" + task.getId(),
                    title,
                    subtitle,
                    "待审批",
                    bizUrl,
                    task.getCreateTime()
            ));
            if (hits.size() >= limit) {
                break;
            }
        }
        return hits;
    }

    private List<SolidGlobalSearchHit> searchStartedInstances(
            String ownerTenantStr,
            String userIdStr,
            String keyword,
            int limit
    ) {
        ProcessInstanceQuery instQuery = new ProcessInstanceQuery();
        instQuery.setStarterId(userIdStr);
        instQuery.setTitleKeyword(keyword);
        instQuery.setCurrent(1L);
        instQuery.setSize((long) limit);

        PageResult<ProcessInstance> page = instanceRepository.findPage(ownerTenantStr, instQuery);
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return Collections.emptyList();
        }
        List<SolidGlobalSearchHit> hits = new ArrayList<>(page.getRecords().size());
        for (ProcessInstance inst : page.getRecords()) {
            if (inst == null || inst.getId() == null) {
                continue;
            }
            String title = StringUtils.hasText(inst.getTitle())
                    ? inst.getTitle().trim()
                    : (StringUtils.hasText(inst.getProcessKey()) ? inst.getProcessKey() + " #" + inst.getId() : "流程实例 #" + inst.getId());
            String subtitle = StringUtils.hasText(inst.getProcessKey())
                    ? "我发起的 · " + inst.getProcessKey()
                    : "我发起的";
            String badge = inst.getStatus() != null ? inst.getStatus().getLabel() : "审批流";
            LocalDateTime updatedAt = inst.getEndTime() != null ? inst.getEndTime() : inst.getStartTime();
            hits.add(new SolidGlobalSearchHit(
                    SolidGlobalSearchCategories.WORKFLOW,
                    "instance:" + inst.getId(),
                    title,
                    subtitle,
                    badge,
                    "/ext/workflow/workbench?tab=started&instanceId=" + inst.getId(),
                    updatedAt
            ));
        }
        return hits;
    }

    private boolean isTenantPackageGranted(Long ownerTenantId) {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return true;
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)) {
            return true;
        }
        RemoteExtensionService remoteExtensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (remoteExtensionService == null) {
            return false;
        }
        List<String> granted = remoteExtensionService.resolveTenantGrantedExtensions(
                ownerTenantId, List.of(ExtWorkflowAutoConfiguration.EXTENSION_ID)
        );
        return !CollectionUtils.isEmpty(granted)
                && granted.stream().anyMatch(ExtWorkflowAutoConfiguration.EXTENSION_ID::equalsIgnoreCase);
    }

    private static boolean containsIgnoreCase(String source, String lowerKeyword) {
        return StringUtils.hasText(source) && source.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }
}
