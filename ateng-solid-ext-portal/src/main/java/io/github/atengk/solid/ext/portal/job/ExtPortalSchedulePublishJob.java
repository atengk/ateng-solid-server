package io.github.atengk.solid.ext.portal.job;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntry;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.PortalEntryStatusEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteMapper;
import io.github.atengk.solid.ext.portal.support.PortalSiteResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 门户内容定时发布跨租户扫表引擎（每 60 秒执行，支持可选 Redisson 短锁防重、双实时租户/套餐门控与条件 CAS 发布）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class ExtPortalSchedulePublishJob {

    private static final int BATCH_SIZE = 100;
    private static final int MAX_BATCHES_PER_RUN = 20;
    private static final long LOCK_LEASE_MILLIS = 50_000L;

    private final ExtPortalEntryMapper entryMapper;
    private final ExtPortalSiteMapper siteMapper;
    private final PortalSiteResolver siteResolver;
    private final PortalSiteCacheService cacheService;
    private final PortalClusterLockSupport lockSupport;

    /**
     * 定时调度入口（默认每 60 秒执行一次）。
     */
    @Scheduled(fixedDelayString = "${ateng.solid.ext.portal.schedule-publish-interval:PT60S}")
    public void scheduledRun() {
        if (!lockSupport.tryAcquire("schedule-publish", LOCK_LEASE_MILLIS)) {
            return;
        }
        try {
            int published = runOnce();
            if (published > 0) {
                log.info("门户定时发布扫表完成，本轮共推进已发布条目数: {}", published);
            }
        } catch (RuntimeException ex) {
            log.warn("门户定时发布扫表执行异常: {}", ex.getMessage(), ex);
        }
    }

    /**
     * 执行单轮跨租户到期定时发布扫表（公开方法便于集成测试与运维确定性触发）。
     *
     * @return 本轮通过租户/套餐双门控并成功 CAS 推进为 {@code PUBLISHED} 的总条目数
     */
    public int runOnce() {
        LocalDateTime now = LocalDateTime.now();
        int totalPublished = 0;

        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            // 1. 跨租户分批拉取到期 SCHEDULED 候选条目（每次上限 100 条）
            List<ExtPortalEntry> dueEntries = TenantContextHolder.runWithoutTenant(() ->
                    entryMapper.selectList(Wrappers.<ExtPortalEntry>lambdaQuery()
                            .eq(ExtPortalEntry::getStatus, PortalEntryStatusEnum.SCHEDULED.getCode())
                            .le(ExtPortalEntry::getPublishTime, now)
                            .orderByAsc(ExtPortalEntry::getPublishTime)
                            .orderByAsc(ExtPortalEntry::getId)
                            .last("LIMIT " + BATCH_SIZE))
            );
            if (dueEntries == null || dueEntries.isEmpty()) {
                break;
            }

            // 2. 按 tenantId 分组，逐租户前置核验租户可用态与门户套餐授权
            Map<Long, List<ExtPortalEntry>> byTenant = new LinkedHashMap<>();
            for (ExtPortalEntry entry : dueEntries) {
                Long tenantId = entry.getTenantId() != null ? entry.getTenantId() : 0L;
                byTenant.computeIfAbsent(tenantId, k -> new ArrayList<>()).add(entry);
            }

            int batchPublished = 0;
            for (Map.Entry<Long, List<ExtPortalEntry>> group : byTenant.entrySet()) {
                Long tenantId = group.getKey();
                if (!siteResolver.isTenantEligibleForPortal(tenantId)) {
                    log.debug("门户定时发布跳过不可用或未授权门户套餐的租户: tenantId={}", tenantId);
                    continue;
                }
                int tenantPublished = promoteTenantEntries(tenantId, group.getValue(), now);
                batchPublished += tenantPublished;
            }

            totalPublished += batchPublished;
            // 若本批未推进任何记录（例如剩余全是已停用租户的到期记录），立即终止循环防死循环
            if (batchPublished == 0 || dueEntries.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalPublished;
    }

    private int promoteTenantEntries(Long tenantId, List<ExtPortalEntry> candidates, LocalDateTime now) {
        return TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> {
            int updatedCount = 0;
            for (ExtPortalEntry entry : candidates) {
                int affected = entryMapper.promoteScheduledToPublished(entry.getId(), tenantId, now);
                if (affected > 0) {
                    updatedCount++;
                }
            }
            if (updatedCount > 0) {
                bumpTenantSiteVersion(tenantId);
                cacheService.evictAllLocalAfterCommit();
            }
            return updatedCount;
        });
    }

    private void bumpTenantSiteVersion(Long tenantId) {
        ExtPortalSite site = siteMapper.selectOne(Wrappers.<ExtPortalSite>lambdaQuery()
                .eq(ExtPortalSite::getTenantId, tenantId)
                .last("LIMIT 1"));
        if (site == null) {
            return;
        }
        long nextVersion = (site.getSiteVersion() != null ? site.getSiteVersion() : 1L) + 1L;
        siteMapper.update(null, Wrappers.<ExtPortalSite>lambdaUpdate()
                .eq(ExtPortalSite::getTenantId, tenantId)
                .eq(ExtPortalSite::getId, site.getId())
                .set(ExtPortalSite::getSiteVersion, nextVersion));
    }
}
