package io.github.atengk.solid.ext.job.local.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 定时任务并发重叠防卫策略枚举（镜像底座 {@code OverlappingStrategy} 编码）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
@EnumAlias("localJobStrategy")
public enum LocalJobStrategyEnum implements IBaseEnum<String> {

    /**
     * 上次未结束时丢弃本次周期
     */
    DISCARD("DISCARD", "丢弃跳过"),

    /**
     * 上次未结束时排队等待执行
     */
    QUEUE("QUEUE", "串行排队"),

    /**
     * 允许同一任务并发执行
     */
    CONCURRENT("CONCURRENT", "并发并行"),

    /**
     * 抢占中断上次执行线程后立即启动本次执行
     */
    INTERRUPT("INTERRUPT", "抢占中断");

    /**
     * 存储与接口编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
