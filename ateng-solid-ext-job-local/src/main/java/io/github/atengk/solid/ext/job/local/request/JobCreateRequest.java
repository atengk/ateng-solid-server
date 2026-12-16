package io.github.atengk.solid.ext.job.local.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 新增白名单动态定时任务请求体。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
public class JobCreateRequest {

    /**
     * 任务唯一名称（创建后不可修改）
     */
    @NotBlank(message = "任务名称不能为空")
    @Pattern(regexp = "^[a-zA-Z0-9][a-zA-Z0-9._-]{1,99}$", message = "任务名称仅支持字母、数字、点、下划线与连字符且长度 2~100")
    private String jobName;

    /**
     * 白名单任务处理器编码
     */
    @NotBlank(message = "白名单处理器编码不能为空")
    @Size(max = 100, message = "处理器编码长度不能超过 100 个字符")
    private String handlerCode;

    /**
     * 触发类型（CRON / FIXED_RATE / FIXED_DELAY / MANUAL）
     */
    @NotBlank(message = "触发类型不能为空")
    @Size(max = 32, message = "触发类型长度不能超过 32 个字符")
    private String triggerType;

    /**
     * 标准 Spring 6 位 Cron 表达式
     */
    @Size(max = 100, message = "Cron 表达式长度不能超过 100 个字符")
    private String cronExpression;

    /**
     * 固定频率间隔（毫秒）
     */
    @Min(value = 100, message = "固定频率间隔不能小于 100 毫秒")
    private Long fixedRateMs;

    /**
     * 固定延迟间隔（毫秒）
     */
    @Min(value = 100, message = "固定延迟间隔不能小于 100 毫秒")
    private Long fixedDelayMs;

    /**
     * 首次启动延迟（毫秒）
     */
    @Min(value = 0, message = "首次启动延迟不能为负数")
    private Long initialDelayMs;

    /**
     * 并发重叠防卫策略（DISCARD / QUEUE / CONCURRENT / INTERRUPT）
     */
    @Size(max = 32, message = "并发策略编码长度不能超过 32 个字符")
    private String strategy;

    /**
     * 单次执行硬超时阈值（毫秒）
     */
    @Min(value = 100, message = "超时阈值不能小于 100 毫秒")
    private Long timeoutMs;

    /**
     * 最大失败重试次数
     */
    @Min(value = 0, message = "最大重试次数不能为负数")
    @Max(value = 20, message = "最大重试次数不能超过 20")
    private Integer maxRetries;

    /**
     * 重试退避间隔（毫秒）
     */
    @Min(value = 100, message = "重试退避间隔不能小于 100 毫秒")
    private Long retryIntervalMs;

    /**
     * 是否开启集群互斥锁
     */
    private Boolean clusterLock;

    /**
     * 集群互斥锁租约时长（毫秒）
     */
    @Min(value = 1000, message = "集群锁租约时长不能小于 1000 毫秒")
    private Long clusterLockLeaseMs;

    /**
     * 集群互斥锁最小持有时长（毫秒）
     */
    @Min(value = 0, message = "集群锁最小持有时长不能为负数")
    private Long clusterLockMinHoldMs;

    /**
     * 任务显式调度时区标识（如 Asia/Shanghai，为空表示沿用引擎全局默认时区）
     */
    @Size(max = 64, message = "调度时区标识长度不能超过 64 个字符")
    private String zone;

    /**
     * 集群互斥锁自动续期覆盖开关（null 沿用全局 / false 关闭 / true 开启）
     */
    private Boolean clusterLockAutoRenew;

    /**
     * 多租户调度模态（IGNORE / PARAM / ITERATE）
     */
    @Size(max = 32, message = "租户模态编码长度不能超过 32 个字符")
    private String tenantMode;

    /**
     * 全租户轮询并发度
     */
    @Min(value = 1, message = "多租户轮询并发度至少为 1")
    @Max(value = 64, message = "多租户轮询并发度不能超过 64")
    private Integer tenantConcurrency;

    /**
     * 初始运行状态（RUNNING / PAUSED）
     */
    @Size(max = 32, message = "任务状态编码长度不能超过 32 个字符")
    private String status;

    /**
     * 任务业务描述
     */
    @Size(max = 500, message = "任务描述长度不能超过 500 个字符")
    private String description;

    /**
     * 动态任务持久化默认 JSON 参数（顶层 JSON Object 字符串）
     */
    private String defaultParams;

    /**
     * 运维备注
     */
    @Size(max = 500, message = "运维备注长度不能超过 500 个字符")
    private String remark;
}
