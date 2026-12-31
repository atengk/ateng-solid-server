package io.github.atengk.solid.ext.portal.job;

import io.github.atengk.solid.ext.portal.cache.PortalCounterService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 门户公开阅读数与下载数异步计数定时刷库任务（每 60 秒批量回库一次）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class ExtPortalCounterFlushJob {

    private final PortalCounterService counterService;

    /**
     * 定时刷回异步阅读量与下载量计数至数据库。
     */
    @Scheduled(fixedDelayString = "${ateng.solid.ext.portal.counter-flush-interval:PT60S}")
    public void flushCounters() {
        try {
            long flushed = counterService.flushAllCounters();
            if (flushed > 0L) {
                log.debug("门户异步计数定时刷库完成，本轮累计回写增量: {}", flushed);
            }
        } catch (RuntimeException ex) {
            log.warn("门户异步计数定时刷库异常: {}", ex.getMessage());
        }
    }
}
