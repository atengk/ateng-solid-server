package io.github.atengk.solid.cloud.auth.extension;

import io.github.atengk.solid.auth.service.ExtensionCatalogProvider;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.support.ExtensionDescriptorSupport;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * 微服务认证壳 {@code @Primary} 扩展目录提供者：
 * 登录前仅采集本壳已注册的登录扩展（零跨服 RPC）；登录后经 Dubbo 与系统服务壳求并集，
 * 对远端成功响应按短 TTL（60s）本地缓存，远端异常执行 Fail-Open 降级且绝不缓存失败状态。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Slf4j
@Primary
@Component
public class CloudExtensionCatalogProvider implements ExtensionCatalogProvider {

    private static final Duration DEFAULT_REMOTE_CACHE_TTL = Duration.ofSeconds(60);

    private final ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider;
    private final RemoteExtensionService remoteExtensionService;
    private final long cacheTtlNanos;
    private final LongSupplier nanoTimeSupplier;
    private final ReentrantLock cacheLock = new ReentrantLock();
    private volatile CachedRemoteExtensions cachedRemoteExtensions;

    /**
     * 构造微服务认证壳扩展目录提供者（默认 60 秒成功缓存 TTL）。
     *
     * @param extensionDescriptorsProvider 本壳扩展描述符提供器
     * @param remoteExtensionService       系统侧扩展远程服务 Dubbo 契约
     */
    @Autowired
    public CloudExtensionCatalogProvider(
            ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider,
            RemoteExtensionService remoteExtensionService
    ) {
        this(extensionDescriptorsProvider, remoteExtensionService, DEFAULT_REMOTE_CACHE_TTL, System::nanoTime);
    }

    CloudExtensionCatalogProvider(
            ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider,
            RemoteExtensionService remoteExtensionService,
            Duration cacheTtl,
            LongSupplier nanoTimeSupplier
    ) {
        this.extensionDescriptorsProvider = extensionDescriptorsProvider;
        this.remoteExtensionService = remoteExtensionService;
        this.cacheTtlNanos = Math.max(0L, cacheTtl != null ? cacheTtl.toNanos() : DEFAULT_REMOTE_CACHE_TTL.toNanos());
        this.nanoTimeSupplier = nanoTimeSupplier != null ? nanoTimeSupplier : System::nanoTime;
    }

    @Override
    public boolean isCloudMode() {
        return true;
    }

    @Override
    public List<ExtensionDescriptorDTO> listBeforeLoginDescriptors() {
        List<ExtensionDescriptorDTO> local = ExtensionDescriptorSupport.toDescriptorList(extensionDescriptorsProvider);
        if (local.isEmpty()) {
            return Collections.emptyList();
        }
        List<ExtensionDescriptorDTO> filtered = local.stream()
                .filter(ExtensionDescriptorDTO::isExposeBeforeLogin)
                .toList();
        return filtered.isEmpty() ? Collections.emptyList() : filtered;
    }

    @Override
    public List<ExtensionDescriptorDTO> listAllDescriptors() {
        List<ExtensionDescriptorDTO> local = ExtensionDescriptorSupport.toDescriptorList(extensionDescriptorsProvider);
        List<ExtensionDescriptorDTO> remote = getRemoteExtensionsWithCache();
        if (remote.isEmpty()) {
            return local;
        }
        if (local.isEmpty()) {
            return remote;
        }
        Map<String, ExtensionDescriptorDTO> merged = new LinkedHashMap<>(local.size() + remote.size());
        mergeInto(merged, local);
        mergeInto(merged, remote);
        return merged.isEmpty() ? Collections.emptyList() : List.copyOf(merged.values());
    }

    @Override
    public List<String> resolveTenantGrantedExtensions(Long ownerTenantId, List<String> candidateExtensionIds) {
        if (ownerTenantId == null || CollectionUtils.isEmpty(candidateExtensionIds)) {
            return Collections.emptyList();
        }
        List<String> normalizedCandidates = ExtensionDescriptorSupport.normalizeExtensionIds(candidateExtensionIds);
        if (normalizedCandidates.isEmpty()) {
            return Collections.emptyList();
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)) {
            return normalizedCandidates;
        }
        try {
            List<String> granted = remoteExtensionService.resolveTenantGrantedExtensions(
                    ownerTenantId, normalizedCandidates
            );
            return ExtensionDescriptorSupport.normalizeExtensionIds(granted);
        } catch (RuntimeException ex) {
            log.warn("Cloud 态调用系统服务裁决租户套餐扩展授权失败，受门禁扩展降级隐藏: ownerTenantId={}, reason={}",
                    ownerTenantId, ex.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 主动清空远端扩展成功缓存（供测试隔离或主动刷新使用）。
     */
    public void evictRemoteCache() {
        cacheLock.lock();
        try {
            this.cachedRemoteExtensions = null;
        } finally {
            cacheLock.unlock();
        }
    }

    private List<ExtensionDescriptorDTO> getRemoteExtensionsWithCache() {
        long now = nanoTimeSupplier.getAsLong();
        CachedRemoteExtensions snapshot = this.cachedRemoteExtensions;
        if (isCacheFresh(snapshot, now)) {
            return snapshot.items();
        }

        cacheLock.lock();
        try {
            now = nanoTimeSupplier.getAsLong();
            snapshot = this.cachedRemoteExtensions;
            if (isCacheFresh(snapshot, now)) {
                return snapshot.items();
            }
            // 拉取远端系统壳扩展列表；成功才写入短 TTL 快照，失败直接 Fail-Open 且不污染缓存
            List<ExtensionDescriptorDTO> remote = remoteExtensionService.listSystemExtensions();
            List<ExtensionDescriptorDTO> safeItems;
            if (CollectionUtils.isEmpty(remote)) {
                safeItems = Collections.emptyList();
            } else {
                Map<String, ExtensionDescriptorDTO> normalized = new LinkedHashMap<>(remote.size());
                mergeInto(normalized, remote);
                safeItems = normalized.isEmpty() ? Collections.emptyList() : List.copyOf(normalized.values());
            }
            if (cacheTtlNanos > 0L) {
                this.cachedRemoteExtensions = new CachedRemoteExtensions(
                        safeItems, nanoTimeSupplier.getAsLong() + cacheTtlNanos
                );
            }
            return safeItems;
        } catch (RuntimeException ex) {
            log.warn("Cloud 态拉取系统侧已启用扩展列表失败，执行 Fail-Open 降级仅返回认证壳本地扩展: {}",
                    ex.getMessage());
            return Collections.emptyList();
        } finally {
            cacheLock.unlock();
        }
    }

    private static boolean isCacheFresh(CachedRemoteExtensions snapshot, long nowNanos) {
        return snapshot != null && (snapshot.expiresAtNanos() - nowNanos) > 0L;
    }

    private static void mergeInto(Map<String, ExtensionDescriptorDTO> target, List<ExtensionDescriptorDTO> source) {
        for (ExtensionDescriptorDTO item : source) {
            if (item == null || !StringUtils.hasText(item.getExtensionId())) {
                continue;
            }
            String id = item.getExtensionId().trim().toLowerCase(Locale.ROOT);
            ExtensionDescriptorDTO normalizedItem = copyNormalized(id, item);
            target.merge(id, normalizedItem, CloudExtensionCatalogProvider::mergeTwo);
        }
    }

    private static ExtensionDescriptorDTO copyNormalized(String id, ExtensionDescriptorDTO item) {
        Map<String, Object> metadata = CollectionUtils.isEmpty(item.getBeforeLoginMetadata())
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(item.getBeforeLoginMetadata()));
        return ExtensionDescriptorDTO.builder()
                .extensionId(id)
                .exposeBeforeLogin(item.isExposeBeforeLogin())
                .beforeLoginMetadata(metadata)
                .monolithOnlyForFrontend(item.isMonolithOnlyForFrontend())
                .tenantPackageGated(item.isTenantPackageGated())
                .build();
    }

    private static ExtensionDescriptorDTO mergeTwo(ExtensionDescriptorDTO first, ExtensionDescriptorDTO second) {
        Map<String, Object> mergedMetadata = Collections.emptyMap();
        if (!CollectionUtils.isEmpty(first.getBeforeLoginMetadata())
                || !CollectionUtils.isEmpty(second.getBeforeLoginMetadata())) {
            Map<String, Object> combined = new LinkedHashMap<>();
            if (!CollectionUtils.isEmpty(first.getBeforeLoginMetadata())) {
                combined.putAll(first.getBeforeLoginMetadata());
            }
            if (!CollectionUtils.isEmpty(second.getBeforeLoginMetadata())) {
                combined.putAll(second.getBeforeLoginMetadata());
            }
            mergedMetadata = Collections.unmodifiableMap(combined);
        }
        return ExtensionDescriptorDTO.builder()
                .extensionId(first.getExtensionId())
                .exposeBeforeLogin(first.isExposeBeforeLogin() || second.isExposeBeforeLogin())
                .beforeLoginMetadata(mergedMetadata)
                .monolithOnlyForFrontend(first.isMonolithOnlyForFrontend() || second.isMonolithOnlyForFrontend())
                .tenantPackageGated(first.isTenantPackageGated() || second.isTenantPackageGated())
                .build();
    }

    private record CachedRemoteExtensions(List<ExtensionDescriptorDTO> items, long expiresAtNanos) {
    }
}
