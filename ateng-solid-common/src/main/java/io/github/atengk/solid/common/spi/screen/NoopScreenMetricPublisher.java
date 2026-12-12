package io.github.atengk.solid.common.spi.screen;

import lombok.extern.slf4j.Slf4j;

import java.util.Map;

/**
 * {@link ScreenMetricPublisher} 默认空实现，在实时大屏扩展未启用或被物理裁剪时提供零阻塞降级保障。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
public class NoopScreenMetricPublisher implements ScreenMetricPublisher {

    @Override
    public void publish(Long tenantId, String metricCode, Map<String, Object> params, Object data) {
        log.debug("实时数据大屏推流器未启用，已静默忽略推流: tenantId={}, metricCode={}", tenantId, metricCode);
    }

    @Override
    public void publish(Long tenantId, String metricCode, Map<String, Object> params, ScreenMetricPayload payload) {
        log.debug("实时数据大屏推流器未启用，已静默忽略载荷推流: tenantId={}, metricCode={}", tenantId, metricCode);
    }
}
