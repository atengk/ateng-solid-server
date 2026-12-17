package io.github.atengk.solid.ext.ai.scheduler;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.util.CollectionUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 知识库摄取租约超时孤儿文档巡检器（每 2 分钟巡检一次，超时未决文档直接翻为 {@code FAILED}，严禁自动死循环重试消耗嵌入额度）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class AiKbLeaseOrphanScheduler implements SchedulingConfigurer {

    /**
     * 租约超时提示信息
     */
    public static final String LEASE_EXPIRED_ERROR_MESSAGE = "摄取超时，请人工重试";

    private static final int BATCH_LIMIT = 200;
    private static final Duration MIN_INTERVAL = Duration.ofSeconds(10);

    private final ExtAiKbDocMapper docMapper;
    private final SolidExtAiProperties properties;

    /**
     * 注册基于强类型配置间隔的周期性巡检任务（零 {@code @Value}）。
     *
     * @param taskRegistrar Spring 定时任务注册器
     */
    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        Duration interval = properties != null && properties.getIngest() != null
                && properties.getIngest().getOrphanScanInterval() != null
                ? properties.getIngest().getOrphanScanInterval()
                : Duration.ofMinutes(2);
        Duration effective = interval.compareTo(MIN_INTERVAL) < 0 ? MIN_INTERVAL : interval;
        taskRegistrar.addFixedDelayTask(this::scanExpiredLeases, effective);
    }

    /**
     * 跨租户扫描租约已过期（默认 5 分钟）的 {@code INDEXING} 文档并将其 CAS 翻为 {@code FAILED}。
     *
     * @return 本轮实际收敛为失败态的孤儿文档数
     */
    public int scanExpiredLeases() {
        return TenantContextHolder.runWithoutTenant(() -> {
            LocalDateTime now = LocalDateTime.now();
            List<ExtAiKbDoc> expiredDocs = docMapper.selectExpiredIndexingDocs(now, BATCH_LIMIT);
            if (CollectionUtils.isEmpty(expiredDocs)) {
                return 0;
            }
            int transitioned = 0;
            for (ExtAiKbDoc doc : expiredDocs) {
                if (doc == null || doc.getId() == null || doc.getTenantId() == null) {
                    continue;
                }
                int updated = docMapper.markLeaseExpiredAsFailed(
                        doc.getId(), doc.getTenantId(), now, LEASE_EXPIRED_ERROR_MESSAGE
                );
                transitioned += updated;
            }
            if (transitioned > 0) {
                log.warn("知识库摄取租约超时孤儿扫描已收敛超时文档为 FAILED 态（不自动重跑）: count={}", transitioned);
            }
            return transitioned;
        });
    }
}
