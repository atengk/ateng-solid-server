package io.github.atengk.solid.ext.job.local.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.github.atengk.boot.core.jackson.NumericLongSerializer;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serial;

/**
 * 定时任务完整详情视图对象（在列表字段基础上补齐策略、超时、默认参数与审计人）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class JobDetailVO extends JobInfoVO {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 首次启动延迟（毫秒）
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private Long initialDelayMs;

    /**
     * 并发重叠防卫策略
     */
    private String strategy;

    /**
     * 单次执行硬超时阈值（毫秒）
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private Long timeoutMs;

    /**
     * 最大失败重试次数
     */
    private Integer maxRetries;

    /**
     * 重试退避间隔（毫秒）
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private Long retryIntervalMs;

    /**
     * 集群互斥锁租约时长（毫秒）
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private Long clusterLockLeaseMs;

    /**
     * 集群互斥锁最小持有时长（毫秒）
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private Long clusterLockMinHoldMs;

    /**
     * 静态注解超时降级方法名（只读）
     */
    private String fallbackMethod;

    /**
     * 全租户轮询并发度
     */
    private Integer tenantConcurrency;

    /**
     * 动态任务持久化默认 JSON 参数
     */
    private String defaultParams;

    /**
     * 运维备注
     */
    private String remark;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 更新人
     */
    private String updateBy;
}
