package io.github.atengk.solid.ext.job.local.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 定时任务单次执行终态日志字典枚举。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
@EnumAlias("jobLogStatus")
public enum JobLogStatusEnum implements IBaseEnum<String> {

    /**
     * 执行成功
     */
    SUCCESS("SUCCESS", "成功"),

    /**
     * 部分成功（多租户遍历模式中部分租户成功、部分租户失败）
     */
    PARTIAL_SUCCESS("PARTIAL_SUCCESS", "部分成功"),

    /**
     * 执行失败
     */
    FAILED("FAILED", "失败"),

    /**
     * 执行超时中断
     */
    TIMEOUT("TIMEOUT", "超时"),

    /**
     * 并发重叠防卫或拦截器丢弃跳过
     */
    DISCARDED("DISCARDED", "并发丢弃"),

    /**
     * 其他节点持有集群锁而跳过本次调度
     */
    SKIPPED_CLUSTER_LOCKED("SKIPPED_CLUSTER_LOCKED", "抢锁跳过"),

    /**
     * 集群锁底层存储异常失败
     */
    CLUSTER_LOCK_ERROR("CLUSTER_LOCK_ERROR", "锁存储异常");

    /**
     * 存储与接口编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
