package io.github.atengk.solid.ext.workspace.service;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.workspace.autoconfigure.ExtWorkspaceAutoConfiguration;
import io.github.atengk.solid.ext.workspace.properties.SolidExtWorkspaceProperties;
import io.github.atengk.solid.ext.workspace.result.ExtWorkspaceResultCode;
import io.github.atengk.solid.ext.workspace.support.ExtWorkspaceAccessSupport;
import io.github.atengk.solid.ext.workspace.support.ExtWorkspaceAccessSupport.WorkspaceActor;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceGlobalSearchVO;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSearchGroupVO;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 桌面命令面板 6 源虚拟线程并发全局聚合检索核心编排服务（零 Servlet 依赖）。
 * <p>
 * 主流程概览：
 * <ul>
 *     <li>请求线程快照采集：校验关键词（1~100 字符）并夹逼单类 {@code limit}（1~10），锁定调用人真实归属租户
 *         {@code ownerTenantId}（无视超管跨租户观察态），实时拉取权限码集合与归属租户已启用扩展集合，构建不可变
 *         {@link SolidGlobalSearchContext} 与 {@link SolidGlobalSearchQuery}。</li>
 *     <li>虚拟线程并发派发与单源硬超时隔离：通过 Java 21 {@link Executors#newVirtualThreadPerTaskExecutor()} 并发调用
 *         就绪的 {@link SolidGlobalSearchProvider}，基于统一截止时间（默认 {@code 1500ms}）回收结果；任一提供者超时或抛异常
 *         仅记录 {@code WARN} 并标注至 {@code degradedCategories}，且显式中断慢任务防止拖慢整体响应。</li>
 * </ul>
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
@RequiredArgsConstructor
public class WorkspaceGlobalSearchService {

    private static final int MAX_KEYWORD_LENGTH = 100;
    private static final long MIN_PROVIDER_TIMEOUT_MS = 50L;
    private static final String ALL_PERMISSION_WILDCARD = "*:*:*";

    private final ObjectProvider<SolidGlobalSearchProvider> providersProvider;
    private final ObjectProvider<RemotePermissionService> remotePermissionServiceProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final SolidExtWorkspaceProperties properties;
    private final ExtWorkspaceAccessSupport accessSupport;

    /**
     * 执行多源并发全局聚合检索。
     *
     * @param rawKeyword    必填检索关键词（去空白后 1~100 字符，违者抛 {@code 130008}）
     * @param rawCategories 可选分类过滤列表（支持逗号分隔或重复参数）
     * @param rawLimit      可选单类结果条数上限（夹逼 {@code 1..10}，默认 {@code 5}）
     * @return 按分类排序的聚合命中结果与降级分类清单
     */
    public WorkspaceGlobalSearchVO search(
            String rawKeyword,
            List<String> rawCategories,
            Integer rawLimit
    ) {
        // 1. 强锁定真实归属租户并校验关键词与分类过滤参数
        WorkspaceActor actor = accessSupport.requireAuthenticatedOwner();
        String keyword = validateAndNormalizeKeyword(rawKeyword);
        Set<String> categoryFilter = normalizeCategories(rawCategories);
        int clampedLimit = SolidGlobalSearchQuery.clampLimit(rawLimit);

        // 2. 在当前请求线程采集不可变实时权限与归属租户启用扩展快照，彻底隔离 Web/ThreadLocal
        Set<String> permissions = loadRealtimePermissions(actor.ownerTenantId(), actor.userId());
        Set<String> enabledExtensions = loadOwnerEnabledExtensions(actor.ownerTenantId());

        SolidGlobalSearchContext context = new SolidGlobalSearchContext(
                actor.ownerTenantId(),
                actor.ownerTenantId(),
                actor.userId(),
                permissions,
                enabledExtensions
        );
        SolidGlobalSearchQuery query = new SolidGlobalSearchQuery(
                actor.ownerTenantId(),
                actor.ownerTenantId(),
                actor.userId(),
                permissions,
                keyword,
                clampedLimit
        );

        // 3. 收集并按 getOrder() 升序筛选就绪的 SolidGlobalSearchProvider
        List<SolidGlobalSearchProvider> orderedProviders = providersProvider.stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(SolidGlobalSearchProvider::getOrder))
                .toList();

        return executeAggregateSearch(orderedProviders, context, query, categoryFilter);
    }

    /**
     * 针对已构造好的不可变上下文与提供者列表执行虚拟线程并发聚合与单源超时降级（便于单测直测并发隔离行为）。
     *
     * @param orderedProviders 已按 {@code getOrder()} 排序的提供者列表
     * @param context          不可变调用上下文
     * @param query            不可变查询入参
     * @param categoryFilter   可选分类过滤集（空集表示不限）
     * @return 聚合检索响应视图
     */
    WorkspaceGlobalSearchVO executeAggregateSearch(
            List<SolidGlobalSearchProvider> orderedProviders,
            SolidGlobalSearchContext context,
            SolidGlobalSearchQuery query,
            Set<String> categoryFilter
    ) {
        Set<String> degradedCategories = new LinkedHashSet<>();
        List<SolidGlobalSearchProvider> activeProviders = new ArrayList<>();

        for (SolidGlobalSearchProvider provider : orderedProviders) {
            String category = normalizeCategoryCode(provider.getCategory());
            if (category == null) {
                continue;
            }
            if (!categoryFilter.isEmpty() && !categoryFilter.contains(category)) {
                continue;
            }
            try {
                if (provider.isEnabledFor(context)) {
                    activeProviders.add(provider);
                }
            } catch (RuntimeException ex) {
                log.warn("全局检索提供者可用性判定异常（已隔离降级）: category={}, provider={}, error={}",
                        category, provider.getClass().getName(), ex.getMessage(), ex);
                degradedCategories.add(category);
            }
        }

        if (activeProviders.isEmpty()) {
            return WorkspaceGlobalSearchVO.builder()
                    .keyword(query.keyword())
                    .totalHits(0)
                    .groups(Collections.emptyList())
                    .degradedCategories(new ArrayList<>(degradedCategories))
                    .build();
        }

        Duration configuredTimeout = properties != null && properties.getSearchProviderTimeout() != null
                ? properties.getSearchProviderTimeout()
                : Duration.ofMillis(1500);
        long timeoutMillis = Math.max(MIN_PROVIDER_TIMEOUT_MS, configuredTimeout.toMillis());
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);

        // 显式调用 shutdownNow 而非阻塞型 executor.close()，确保超时慢任务立即被中断且绝不拖慢接口返回
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        List<ProviderTask> tasks = new ArrayList<>(activeProviders.size());
        try {
            for (SolidGlobalSearchProvider provider : activeProviders) {
                String category = normalizeCategoryCode(provider.getCategory());
                Future<List<SolidGlobalSearchHit>> future = executor.submit(() -> provider.search(query));
                tasks.add(new ProviderTask(category, provider.getOrder(), provider.getClass().getSimpleName(), future));
            }

            Map<String, GroupAccumulator> grouped = new LinkedHashMap<>();
            for (ProviderTask task : tasks) {
                long remainingNanos = Math.max(0L, deadlineNanos - System.nanoTime());
                try {
                    List<SolidGlobalSearchHit> rawHits = task.future().get(remainingNanos, TimeUnit.NANOSECONDS);
                    if (CollectionUtils.isEmpty(rawHits)) {
                        continue;
                    }
                    GroupAccumulator acc = grouped.computeIfAbsent(
                            task.category(),
                            key -> new GroupAccumulator(task.category(), task.order())
                    );
                    for (SolidGlobalSearchHit hit : rawHits) {
                        if (hit == null) {
                            continue;
                        }
                        if (acc.hits.size() >= query.limit()) {
                            break;
                        }
                        acc.hits.add(hit);
                    }
                } catch (TimeoutException ex) {
                    task.future().cancel(true);
                    degradedCategories.add(task.category());
                    log.warn("全局检索提供者执行超时（{}ms，已中断降级）: category={}, provider={}",
                            timeoutMillis, task.category(), task.providerName());
                } catch (ExecutionException ex) {
                    degradedCategories.add(task.category());
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    log.warn("全局检索提供者执行异常（已隔离降级）: category={}, provider={}, error={}",
                            task.category(), task.providerName(), cause.getMessage(), cause);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    task.future().cancel(true);
                    degradedCategories.add(task.category());
                    log.warn("全局检索等待被中断（已降级）: category={}, provider={}",
                            task.category(), task.providerName());
                }
            }

            List<WorkspaceSearchGroupVO> groups = new ArrayList<>(grouped.size());
            int totalHits = 0;
            for (GroupAccumulator acc : grouped.values()) {
                if (!acc.hits.isEmpty()) {
                    totalHits += acc.hits.size();
                    groups.add(WorkspaceSearchGroupVO.builder()
                            .category(acc.category)
                            .order(acc.order)
                            .hits(List.copyOf(acc.hits))
                            .build());
                }
            }

            return WorkspaceGlobalSearchVO.builder()
                    .keyword(query.keyword())
                    .totalHits(totalHits)
                    .groups(groups)
                    .degradedCategories(new ArrayList<>(degradedCategories))
                    .build();
        } finally {
            for (ProviderTask task : tasks) {
                if (!task.future().isDone()) {
                    task.future().cancel(true);
                }
            }
            executor.shutdownNow();
        }
    }

    /**
     * 校验并规范化检索关键词（去除首尾空白后须为 1~100 字符，否则抛 {@code 130008}）。
     *
     * @param rawKeyword 原始关键词
     * @return 规范化后的非空关键词
     */
    public static String validateAndNormalizeKeyword(String rawKeyword) {
        String trimmed = WorkspaceSyncValidator.trimToNull(rawKeyword);
        if (trimmed == null || trimmed.length() > MAX_KEYWORD_LENGTH) {
            throw new BusinessException(
                    ExtWorkspaceResultCode.WORKSPACE_SEARCH_KEYWORD_INVALID,
                    "检索关键词长度须在 1~" + MAX_KEYWORD_LENGTH + " 个字符之间"
            );
        }
        return trimmed;
    }

    /**
     * 解析并归一化可选分类过滤参数（支持逗号分隔与重复传参，去空白并转为大写）。
     *
     * @param rawCategories 原始分类参数集合
     * @return 规范化后的分类过滤集合（空集表示不过滤）
     */
    public static Set<String> normalizeCategories(List<String> rawCategories) {
        if (CollectionUtils.isEmpty(rawCategories)) {
            return Collections.emptySet();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : rawCategories) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            for (String token : item.split(",")) {
                String code = normalizeCategoryCode(token);
                if (code != null) {
                    normalized.add(code);
                }
            }
        }
        return normalized.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(normalized);
    }

    private Set<String> loadRealtimePermissions(Long ownerTenantId, Long userId) {
        RemotePermissionService permissionService = remotePermissionServiceProvider != null
                ? remotePermissionServiceProvider.getIfAvailable()
                : null;
        if (permissionService != null) {
            return TenantContextHolder.runWithTenant(ownerTenantId, () -> {
                Set<String> permissions = new LinkedHashSet<>();
                List<String> roleKeys = permissionService.getRoleKeysByUserId(ownerTenantId, userId);
                if (!CollectionUtils.isEmpty(roleKeys)) {
                    boolean platformSuperAdmin = SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)
                            && roleKeys.stream().anyMatch(SolidConstants.SUPER_ADMIN_ROLE::equals);
                    if (platformSuperAdmin) {
                        permissions.add(ALL_PERMISSION_WILDCARD);
                        return permissions;
                    }
                    for (String roleKey : roleKeys) {
                        if (!StringUtils.hasText(roleKey)) {
                            continue;
                        }
                        List<String> rolePerms = permissionService.getPermissionsByRoleKey(ownerTenantId, roleKey);
                        if (!CollectionUtils.isEmpty(rolePerms)) {
                            permissions.addAll(rolePerms);
                        }
                    }
                }
                List<String> directPerms = permissionService.getDirectPermissionsByUserId(ownerTenantId, userId);
                if (!CollectionUtils.isEmpty(directPerms)) {
                    permissions.addAll(directPerms);
                }
                return permissions;
            });
        }
        Set<String> fallback = LoginHelper.getPermissions(SolidConstants.ADMIN_LOGIN_TYPE);
        return CollectionUtils.isEmpty(fallback) ? Collections.emptySet() : fallback;
    }

    private Set<String> loadOwnerEnabledExtensions(Long ownerTenantId) {
        RemoteExtensionService extensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (extensionService == null) {
            return Set.of(ExtWorkspaceAutoConfiguration.EXTENSION_ID);
        }
        List<ExtensionDescriptorDTO> descriptors = extensionService.listSystemExtensions();
        if (CollectionUtils.isEmpty(descriptors)) {
            return Set.of(ExtWorkspaceAutoConfiguration.EXTENSION_ID);
        }

        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        boolean multiTenantGatedCheck = tenantProps != null
                && tenantProps.isEnabled()
                && !SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId);

        Set<String> enabled = new LinkedHashSet<>();
        List<String> gatedCandidates = new ArrayList<>();
        for (ExtensionDescriptorDTO descriptor : descriptors) {
            if (descriptor == null || !StringUtils.hasText(descriptor.getExtensionId())) {
                continue;
            }
            String extId = descriptor.getExtensionId().trim();
            if (!descriptor.isTenantPackageGated() || !multiTenantGatedCheck) {
                enabled.add(extId);
            } else {
                gatedCandidates.add(extId);
            }
        }
        if (!gatedCandidates.isEmpty()) {
            List<String> granted = extensionService.resolveTenantGrantedExtensions(ownerTenantId, gatedCandidates);
            if (!CollectionUtils.isEmpty(granted)) {
                enabled.addAll(granted);
            }
        }
        enabled.add(ExtWorkspaceAutoConfiguration.EXTENSION_ID);
        return enabled;
    }

    private static String normalizeCategoryCode(String raw) {
        String trimmed = WorkspaceSyncValidator.trimToNull(raw);
        return trimmed != null ? trimmed.toUpperCase(Locale.ROOT) : null;
    }

    private record ProviderTask(
            String category,
            int order,
            String providerName,
            Future<List<SolidGlobalSearchHit>> future
    ) {
    }

    private static final class GroupAccumulator {

        private final String category;
        private final int order;
        private final List<SolidGlobalSearchHit> hits = new ArrayList<>();

        private GroupAccumulator(String category, int order) {
            this.category = category;
            this.order = order;
        }
    }
}
