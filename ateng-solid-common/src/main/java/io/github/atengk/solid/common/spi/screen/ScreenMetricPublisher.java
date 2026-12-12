package io.github.atengk.solid.common.spi.screen;

import java.util.Map;

/**
 * 大屏事件驱动指标推流门面，扩展关闭或被物理裁剪时自动装配 {@code Noop} 空实现以保障业务侧零阻塞。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface ScreenMetricPublisher {

    /**
     * 向指定租户下引用了该 {@code metricCode} 的在线大屏群组推流（活跃事务内自动挂接 {@code afterCommit}）。
     *
     * @param tenantId   所属租户主键（平台默认租户为 {@code 0L}）
     * @param metricCode 指标编码
     * @param params     关联参数映射
     * @param data       规范指标数据对象
     */
    void publish(Long tenantId, String metricCode, Map<String, Object> params, Object data);

    /**
     * 向指定租户下引用了该 {@code metricCode} 的在线大屏群组推送完整精确载荷（活跃事务内自动挂接 {@code afterCommit}）。
     *
     * @param tenantId   所属租户主键（平台默认租户为 {@code 0L}）
     * @param metricCode 指标编码
     * @param params     关联参数映射
     * @param payload    完整外层规范指标载荷
     */
    void publish(Long tenantId, String metricCode, Map<String, Object> params, ScreenMetricPayload payload);
}
