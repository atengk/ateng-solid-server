package io.github.atengk.solid.ext.job.local.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 平台轻量定时任务台账持久层实体，映射平台无租户全局表 {@code ext_job}。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_job")
public class ExtJob extends BaseLogicEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 任务唯一名称（创建后不可改）
     */
    private String jobName;

    /**
     * 任务来源（STATIC / DYNAMIC）
     */
    private String jobSource;

    /**
     * 白名单处理器编码（DYNAMIC 必填，STATIC 为空）
     */
    private String handlerCode;

    /**
     * 触发类型（CRON / FIXED_RATE / FIXED_DELAY / MANUAL）
     */
    private String triggerType;

    /**
     * 标准 Spring 6 位 Cron 表达式
     */
    private String cronExpression;

    /**
     * 固定频率间隔（毫秒）
     */
    private Long fixedRateMs;

    /**
     * 固定延迟间隔（毫秒）
     */
    private Long fixedDelayMs;

    /**
     * 首次启动延迟（毫秒）
     */
    private Long initialDelayMs;

    /**
     * 并发重叠防卫策略（DISCARD / QUEUE / CONCURRENT / INTERRUPT）
     */
    private String strategy;

    /**
     * 单次执行硬超时阈值（毫秒）
     */
    private Long timeoutMs;

    /**
     * 最大重试次数
     */
    private Integer maxRetries;

    /**
     * 重试退避间隔（毫秒）
     */
    private Long retryIntervalMs;

    /**
     * 是否开启集群互斥锁（0关 / 1开）
     */
    private Integer clusterLock;

    /**
     * 集群互斥锁租约时长（毫秒）
     */
    private Long clusterLockLeaseMs;

    /**
     * 集群互斥锁最小持有时长（毫秒）
     */
    private Long clusterLockMinHoldMs;

    /**
     * 任务显式调度时区标识（如 Asia/Shanghai，NULL 表示沿用全局默认时区）
     */
    private String zone;

    /**
     * 集群互斥锁看门狗自动续期覆盖开关（NULL 沿用全局 / 0 关闭 / 1 开启）
     */
    private Integer clusterLockAutoRenew;

    /**
     * 静态注解声明的超时降级方法名（只读）
     */
    private String fallbackMethod;

    /**
     * 多租户调度模态（IGNORE / PARAM / ITERATE）
     */
    private String tenantMode;

    /**
     * 全租户轮询并发度
     */
    private Integer tenantConcurrency;

    /**
     * 运行生命周期状态（RUNNING / PAUSED）
     */
    private String status;

    /**
     * 任务业务描述
     */
    private String description;

    /**
     * 动态任务持久化默认 JSON 参数（对象字符串）
     */
    private String defaultParams;

    /**
     * 运维备注
     */
    private String remark;

    /**
     * 集群最近触发时间（单调回写）
     */
    private LocalDateTime lastFireTime;

    /**
     * 集群最近完成时间
     */
    private LocalDateTime lastFinishTime;

    /**
     * 集群最近执行耗时（毫秒）
     */
    private Long lastDurationMs;

    /**
     * 集群最近执行终态
     */
    private String lastStatus;

    /**
     * 集群最近执行链路追踪 ID
     */
    private String lastTraceId;

    /**
     * 集群最近执行结果摘要
     */
    private String lastResultMsg;
}
