package io.github.atengk.solid.common.spi.screen;

import java.util.List;
import java.util.Map;

/**
 * 白名单大屏指标数据提供者 SPI，由业务或扩展模块实现并注册为 Spring Bean。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface SolidMetricDataProvider {

    /**
     * 声明本提供者托管的白名单指标定义集合。
     *
     * @return 不可变白名单指标定义列表
     */
    List<ScreenMetricDefinition> getDefinitions();

    /**
     * 按权威工作租户与白名单清洗后的参数执行单次指标采样。
     *
     * @param tenantId   权威租户主键（平台默认租户为 {@code 0L}）
     * @param metricCode 指标编码
     * @param params     经参数 Schema 清洗校验后的不可变参数映射
     * @return 规范指标载荷
     */
    ScreenMetricPayload query(Long tenantId, String metricCode, Map<String, Object> params);
}
