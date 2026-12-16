package io.github.atengk.solid.ext.job.local.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.github.atengk.boot.core.jackson.NumericLongSerializer;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 定时任务台账列表视图对象（叠加当前节点调度运行态观测数据）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@NoArgsConstructor
public class JobInfoVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 任务雪花主键
     */
    private Long id;

    /**
     * 任务唯一名称
     */
    private String jobName;

    /**
     * 任务来源（STATIC / DYNAMIC）
     */
    private String jobSource;

    /**
     * 白名单处理器编码（DYNAMIC 有效，STATIC 为空）
     */
    private String handlerCode;

    /**
     * 白名单处理器展示名称（动态拼装）
     */
    private String handlerDisplayName;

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
    @JsonSerialize(using = NumericLongSerializer.class)
    private Long fixedRateMs;

    /**
     * 固定延迟间隔（毫秒）
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private Long fixedDelayMs;

    /**
     * 持久化生命周期状态（RUNNING / PAUSED）
     */
    private String status;

    /**
     * 本节点调度引擎实时注册态（REGISTERED / UNREGISTERED / MISSING_HANDLER）
     */
    private String runtimeState;

    /**
     * 是否开启集群互斥锁
     */
    private Boolean clusterLock;

    /**
     * 数据库配置态显式调度时区（为空表示未单独配置，继承全局默认）
     */
    private String zone;

    /**
     * 调度引擎当前实际生效时区标识
     */
    private String effectiveZone;

    /**
     * 数据库三态配置集群锁自动续期覆盖（null 继承全局 / false 关闭 / true 开启）
     */
    private Boolean clusterLockAutoRenew;

    /**
     * 调度引擎当前实际生效的集群锁自动续期开关
     */
    private Boolean effectiveClusterLockAutoRenew;

    /**
     * 多租户调度模态（IGNORE / PARAM / ITERATE）
     */
    private String tenantMode;

    /**
     * 任务业务描述
     */
    private String description;

    /**
     * 下次计划触发时间（本节点调度引擎实时推算，暂停或未注册时为空）
     */
    private LocalDateTime nextExecutionTime;

    /**
     * 当前节点是否正在执行中
     */
    private boolean executing;

    /**
     * 当前任务集群互斥锁是否被持有
     */
    private boolean clusterLocked;

    /**
     * 集群最近触发时间
     */
    private LocalDateTime lastFireTime;

    /**
     * 集群最近完成时间
     */
    private LocalDateTime lastFinishTime;

    /**
     * 集群最近执行耗时（毫秒）
     */
    @JsonSerialize(using = NumericLongSerializer.class)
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

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 最近人工编辑更新时间
     */
    private LocalDateTime updateTime;
}
